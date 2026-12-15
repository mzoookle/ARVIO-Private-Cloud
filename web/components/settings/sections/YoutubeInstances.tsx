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
import { Group, SectionHeader } from "../ui";
import "@/components/youtube/youtube.css";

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
  function choose(mode:YoutubeBackend){
    setModeError("");
    if(mode==='invidious'){
      try{writeDirectfinPreference(accountId,profile,{backend:'invidious'});setDraftMode(null);}
      catch{setModeError('Could not save the local backend preference.');}
    } else setDraftMode('directfin');
  }
  const youtube=useSyncedYoutubeOrigin(accountId);
  const sponsor=useSponsorPolicy(accountId,profileId,false);
  return <><SectionHeader title="YouTube" description="Choose a YouTube backend for this profile on this browser."/>
    <Group title="YouTube backend"><div className="yt-actions" role="group" aria-label="YouTube backend">
      <button type="button" className="yt-button yt-pill" aria-pressed={mode==='invidious'} onClick={()=>choose('invidious')}>Invidious</button>
      <button type="button" className="yt-button yt-pill" aria-pressed={mode==='directfin'} onClick={()=>choose('directfin')}>Directfin</button>
    </div><p>Switching to Invidious clears the saved Directfin credential on this browser.</p>{modeError&&<p role="alert">{modeError}</p>}</Group>
    {mode==='directfin'?<Group title="Directfin"><DirectfinEditor key={local.revision||'new'} accountId={accountId} profile={profile} savedOrigin={connection?.origin??''} saved={!!connection} onSaved={()=>setDraftMode(null)}/></Group>:<>
    <Group title="Invidious"><OriginEditor label="Invidious instance URL" value={youtube.origin} ready={youtube.ready&&!youtube.error} error={youtube.error} validate={raw=>{
      const value=raw.trim()?normalizeYoutubeOrigin(raw):"";
      return value&&window.location.protocol==="https:"&&!value.startsWith("https://")?null:value;
    }} save={value=>saveSyncedYoutubeOrigin(accountId,value)}/></Group>
    <Group title="SponsorBlock"><OriginEditor label="SponsorBlock instance URL" value={sponsor.policy.origin} ready={sponsor.ready&&!sponsor.error} error={sponsor.error} validate={raw=>sponsorOrigin(raw.trim())} save={value=>saveSponsorOrigin(accountId,profileId,false,value)}/></Group></>}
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
      writeDirectfinPreference(accountId,profile,{backend:'directfin',connection:{origin:candidate.origin,key:entered,revision:crypto.randomUUID()}});
      onSaved();
    }catch(error){if(!controller.signal.aborted)setMessage(directfinDiagnosticMessage(error,'Could not test or save the Directfin connection.'));}
    finally{if(active.current===controller&&!controller.signal.aborted)setBusy(false);}
  }
  function disconnect(){
    active.current?.abort();setBusy(false);setKey('');setOrigin('');
    try{writeDirectfinPreference(accountId,profile,{backend:'directfin',connection:null});onSaved();setMessage('Disconnected.');}
    catch{setMessage('Could not clear the local connection.');}
  }
  return <form className="yt-config" autoComplete="off" onSubmit={event=>{event.preventDefault();void save();}}>
    <p>{saved?'A Directfin connection is saved on this browser. Enter the personal key again to replace or retest it.':'Configure the Directfin Invidious-compatible HTTPS listener and personal API key.'}</p>
    <label>Directfin API URL<input type="url" required value={origin} disabled={busy} onChange={e=>setOrigin(e.target.value)} placeholder="https://directfin.example.net"/></label>
    <label>Personal API key<input type="password" autoComplete="off" spellCheck={false} required value={key} disabled={busy} onChange={e=>setKey(e.target.value)}/></label>
    <p>Stored only in this browser, not synchronized to Private Cloud. Use a trusted browser; scripts on this origin can access local storage.</p>
    <p>SponsorBlock is provided by Directfin. Playback and account features will be enabled in subsequent updates.</p>
    {message&&<p role="status">{message}</p>}
    <div className="yt-actions"><button type="submit" className="yt-button yt-primary" disabled={busy||!key.trim()||!origin.trim()}>{busy?'Testing…':'Test connection and save'}</button><button type="button" className="yt-button" onClick={disconnect}>Disconnect</button></div>
  </form>;
}
function OriginEditor({label,value,ready,error,validate,save}:{label:string;value:string;ready:boolean;error?:string;validate:(value:string)=>string|null;save:(value:string)=>Promise<void>}) {
  const [draft,setDraft]=useState<string|null>(null),[busy,setBusy]=useState(false),[message,setMessage]=useState("");
  return <form className="yt-config" onSubmit={event=>{event.preventDefault();const next=validate(draft??value);if(next===null){setMessage("Enter a valid origin without credentials or a path. HTTPS is required for secure playback.");return;}setBusy(true);setMessage("");void save(next).then(()=>{setDraft(next);setMessage(next?"Saved.":"Disabled.");},()=>setMessage("Could not save the server setting. Try again.")).finally(()=>setBusy(false));}}>
    <label>{label}<input type="url" value={draft??value} disabled={!ready||busy} onChange={event=>setDraft(event.target.value)} placeholder="https://example.net" style={{width:"100%"}}/></label>
    {error&&<p role="alert">{error}</p>}{message&&<p role="status">{message}</p>}
    <div className="yt-actions"><button type="submit" className="yt-button" disabled={!ready||busy}>Save</button><button type="button" className="yt-button" disabled={!ready||busy} onClick={()=>setDraft("")}>Clear (then Save to disable)</button></div>
  </form>;
}
