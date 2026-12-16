"use client";
import { useEffect, useRef, useState } from "react";
import { useAppPick } from "@/lib/store";
import { useSyncedYoutubeOrigin, saveSyncedYoutubeOrigin } from "@/lib/youtube/sync";
import { useSponsorPolicy, saveSponsorOrigin } from "@/lib/youtube/sponsorSync";
import { normalizeYoutubeOrigin } from "@/lib/youtube/provider";
import { sponsorOrigin } from "@/lib/youtube/sponsor";
import { useDirectfinPreference, writeDirectfinPreference } from "@/lib/youtube/directfinPreference";
import { DirectfinYoutubeTransport, directfinDiagnosticMessage } from "@/lib/youtube/directfinTransport";
import type { YoutubeProfileScope, YoutubeBackend } from "@/lib/youtube/directfinConfig";
import { Group, SectionHeader, Segmented, ScopeBadge } from "../ui";

export function YoutubeInstancesSection() {
  const {auth,activeProfile}=useAppPick("auth","activeProfile");
  if(!activeProfile||activeProfile.isKidsProfile===true)return <p>Only adult profiles can configure YouTube instances.</p>;
  return <AdultInstances key={JSON.stringify([auth?.userId,activeProfile.id])} accountId={auth?.userId} profile={activeProfile}/>;
}
function AdultInstances({accountId,profile}:{accountId?:string;profile:YoutubeProfileScope}) {
  const profileId=profile.id;
  const {profiles}=useAppPick("profiles");
  const local=useDirectfinPreference(accountId,profile,profiles);
  const [draftMode,setDraftMode]=useState<YoutubeBackend|null>(null);
  const [modeError,setModeError]=useState("");
  const mode=draftMode??local.preference.backend;
  const connection=local.preference.backend==='directfin'?local.preference.connection:null;
  async function choose(mode:YoutubeBackend){
    setModeError("");
    if(mode==='invidious'){
      try{await writeDirectfinPreference(accountId,profile,{backend:'invidious'});setDraftMode(null);}
      catch{setModeError('Could not save the backend preference.');}
    } else setDraftMode('directfin');
  }
  const youtube=useSyncedYoutubeOrigin(accountId,profileId);
  const sponsor=useSponsorPolicy(accountId,profileId,false);
  return <><SectionHeader title="YouTube" description="Choose a YouTube backend for this profile for this profile."/>
    <Group title="YouTube backend" description={<>Select the service used to browse and play videos. <ScopeBadge scope={accountId?"all":"browser"}/></>}>
      <div className="st-tabs"><Segmented label="YouTube backend" value={mode} onChange={choose} options={[["invidious","Invidious"],["directfin","Directfin"]]}/></div>
      <p className="st-note">Switching to Invidious clears the saved Directfin credential for this profile.</p>{modeError&&<p className="st-error" role="alert">{modeError}</p>}</Group>
    {mode==='directfin'?<Group title="Directfin" description={<>Connect the Invidious-compatible HTTPS API with your personal key. Signed-in accounts sync the URL and key across devices. <ScopeBadge scope={accountId?"all":"browser"}/></>}><DirectfinEditor key={local.revision||'new'} accountId={accountId} profile={profile} savedOrigin={connection?.origin??''} saved={!!connection} onSaved={()=>setDraftMode(null)}/></Group>:<>
    <Group title="Invidious" description={<>Set the instance used for browsing and playback. <ScopeBadge scope={accountId?"all":"browser"}/></>}><OriginEditor label="Invidious instance URL" value={youtube.origin} ready={youtube.ready&&!youtube.error} error={youtube.error} validate={raw=>{
      const value=raw.trim()?normalizeYoutubeOrigin(raw):"";
      return value&&window.location.protocol==="https:"&&!value.startsWith("https://")?null:value;
    }} save={value=>saveSyncedYoutubeOrigin(accountId,value,profileId)}/></Group>
    <Group title="SponsorBlock" description={<>Set the SponsorBlock instance. <ScopeBadge scope={accountId?"all":"browser"}/></>}><OriginEditor label="SponsorBlock instance URL" value={sponsor.policy.origin} ready={sponsor.ready&&!sponsor.error} error={sponsor.error} validate={raw=>sponsorOrigin(raw.trim())} save={value=>saveSponsorOrigin(accountId,profileId,false,value)}/></Group></>}
  </>;
}
function DirectfinEditor({accountId,profile,savedOrigin,saved,onSaved}:{accountId?:string;profile:YoutubeProfileScope;savedOrigin:string;saved:boolean;onSaved:()=>void}) {
  const [origin,setOrigin]=useState(savedOrigin),[key,setKey]=useState(''),[busy,setBusy]=useState(false),[message,setMessage]=useState('');
  const active=useRef<AbortController|null>(null);
  useEffect(()=>()=>{active.current?.abort();},[]);
  async function save(){
    active.current?.abort();const controller=new AbortController();active.current=controller;
    const entered=key.trim();setKey('');setBusy(true);setMessage('');
    try{
      const candidate=new DirectfinYoutubeTransport(origin,entered);
      await candidate.testConnection(controller.signal);
      if(controller.signal.aborted)return;
      await writeDirectfinPreference(accountId,profile,{backend:'directfin',connection:{origin:candidate.origin,key:entered,revision:crypto.randomUUID()}});
      onSaved();
    }catch(error){if(!controller.signal.aborted)setMessage(directfinDiagnosticMessage(error,'Could not test or save the Directfin connection.'));}
    finally{if(active.current===controller&&!controller.signal.aborted)setBusy(false);}
  }
  async function disconnect(){
    active.current?.abort();setBusy(false);setKey('');setOrigin('');
    try{await writeDirectfinPreference(accountId,profile,{backend:'directfin',connection:null});onSaved();setMessage('Disconnected.');}
    catch{setMessage('Could not clear the connection.');}
  }
  return <>
    <div className="st-item"><div className="st-item-main"><strong>Directfin API</strong><span className="st-item-sub">{saved?'Connection saved for this profile.':'No saved connection.'}</span></div><span className={`st-status ${saved?'st-status-ok':'st-status-off'}`}>{saved?'Saved':'Not configured'}</span></div>
    <form className="st-form" autoComplete="off" onSubmit={event=>{event.preventDefault();void save();}}>
      <input className="st-input" aria-label="Directfin API URL" type="url" required value={origin} disabled={busy} onChange={e=>setOrigin(e.target.value)} placeholder="https://directfin.example.net"/>
      <input className="st-input" aria-label="Personal API key" placeholder={saved?'Personal API key (re-enter to retest)':'Personal API key'} type="password" autoComplete="new-password" spellCheck={false} required value={key} disabled={busy} onChange={e=>setKey(e.target.value)}/>
      <span className="st-row-hint">Credentials stay in this browser, not Private Cloud. Use a trusted browser; scripts on this origin can access local storage.</span>
      <span className="st-row-hint">Directfin provides playback, captions and SponsorBlock. Adult account features require browser account access on the server. Kids use their ARVIO profile library, synced through Cloud when signed in.</span>
      {message&&<span className="st-row-hint" role="status">{message}</span>}
      <div className="st-form-actions"><button type="submit" className="st-btn is-primary" disabled={busy||!key.trim()||!origin.trim()}>{busy?'Testing…':'Test connection and save'}</button><button type="button" className="st-btn" disabled={!saved&&!busy} onClick={disconnect}>Disconnect</button></div>
    </form>
  </>;
}
function OriginEditor({label,value,ready,error,validate,save}:{label:string;value:string;ready:boolean;error?:string;validate:(value:string)=>string|null;save:(value:string)=>Promise<void>}) {
  const [draft,setDraft]=useState<string|null>(null),[busy,setBusy]=useState(false),[message,setMessage]=useState("");
  return <form className="st-form" onSubmit={event=>{event.preventDefault();const next=validate(draft??value);if(next===null){setMessage("Enter a valid origin without credentials or a path. HTTPS is required for secure playback.");return;}setBusy(true);setMessage("");void save(next).then(()=>{setDraft(next);setMessage(next?"Saved.":"Disabled.");},()=>setMessage("Could not save the server setting. Try again.")).finally(()=>setBusy(false));}}>
    <input className="st-input" aria-label={label} type="url" value={draft??value} disabled={!ready||busy} onChange={event=>setDraft(event.target.value)} placeholder="https://example.net"/>
    {error&&<span className="st-row-hint" role="alert">{error}</span>}{message&&<span className="st-row-hint" role="status">{message}</span>}
    <div className="st-form-actions"><button type="submit" className="st-btn is-primary" disabled={!ready||busy}>Save</button><button type="button" className="st-btn" disabled={!ready||busy} onClick={()=>setDraft("")}>Clear (then Save to disable)</button></div>
  </form>;
}
