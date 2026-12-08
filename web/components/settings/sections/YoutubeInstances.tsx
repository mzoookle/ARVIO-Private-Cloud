"use client";
import { useState } from "react";
import { useAppPick } from "@/lib/store";
import { useSyncedYoutubeOrigin, saveSyncedYoutubeOrigin } from "@/lib/youtube/sync";
import { useSponsorPolicy, saveSponsorOrigin } from "@/lib/youtube/sponsorSync";
import { normalizeYoutubeOrigin } from "@/lib/youtube/provider";
import { sponsorOrigin } from "@/lib/youtube/sponsor";
import { Group, SectionHeader } from "../ui";
import "@/components/youtube/youtube.css";

export function YoutubeInstancesSection() {
  const {auth,activeProfile}=useAppPick("auth","activeProfile");
  if(!activeProfile||activeProfile.isKidsProfile===true)return <p>Only adult profiles can configure YouTube instances.</p>;
  return <AdultInstances key={JSON.stringify([auth?.userId,activeProfile.id])} accountId={auth?.userId} profileId={activeProfile.id}/>;
}
function AdultInstances({accountId,profileId}:{accountId?:string;profileId:string}) {
  const youtube=useSyncedYoutubeOrigin(accountId);
  const sponsor=useSponsorPolicy(accountId,profileId,false);
  return <><SectionHeader title="YouTube" description="Account-wide server origins. If no preference is saved, the deployment default is used. Saving an empty value explicitly disables the server."/>
    <Group title="Invidious"><OriginEditor label="Invidious instance URL" value={youtube.origin} ready={youtube.ready&&!youtube.error} error={youtube.error} validate={raw=>{
      const value=raw.trim()?normalizeYoutubeOrigin(raw):"";
      return value&&window.location.protocol==="https:"&&!value.startsWith("https://")?null:value;
    }} save={value=>saveSyncedYoutubeOrigin(accountId,value)}/></Group>
    <Group title="SponsorBlock"><OriginEditor label="SponsorBlock instance URL" value={sponsor.policy.origin} ready={sponsor.ready&&!sponsor.error} error={sponsor.error} validate={raw=>sponsorOrigin(raw.trim())} save={value=>saveSponsorOrigin(accountId,profileId,false,value)}/></Group>
  </>;
}
function OriginEditor({label,value,ready,error,validate,save}:{label:string;value:string;ready:boolean;error?:string;validate:(value:string)=>string|null;save:(value:string)=>Promise<void>}) {
  const [draft,setDraft]=useState<string|null>(null),[busy,setBusy]=useState(false),[message,setMessage]=useState("");
  return <form className="yt-config" onSubmit={event=>{event.preventDefault();const next=validate(draft??value);if(next===null){setMessage("Enter a valid origin without credentials or a path. HTTPS is required for secure playback.");return;}setBusy(true);setMessage("");void save(next).then(()=>{setDraft(next);setMessage(next?"Saved.":"Disabled.");},()=>setMessage("Could not save the server setting. Try again.")).finally(()=>setBusy(false));}}>
    <label>{label}<input type="url" value={draft??value} disabled={!ready||busy} onChange={event=>setDraft(event.target.value)} placeholder="https://example.net" style={{width:"100%"}}/></label>
    {error&&<p role="alert">{error}</p>}{message&&<p role="status">{message}</p>}
    <div className="yt-actions"><button type="submit" className="yt-button" disabled={!ready||busy}>Save</button><button type="button" className="yt-button" disabled={!ready||busy} onClick={()=>setDraft("")}>Clear (then Save to disable)</button></div>
  </form>;
}
