"use client";
import { savePlayer } from '@/lib/youtube/settingsCloud';
import { useState } from "react";
import { readScopedYoutubePlaybackDefaults, saveScopedYoutubePlaybackDefaults, youtubeDefaultHeights, type KidsPlaybackScope } from "@/lib/youtube/playbackDefaults";

export function YoutubePlaybackDefaults({onClose,allowComments=true,kidsScope}:{onClose:()=>void;allowComments?:boolean;kidsScope?:KidsPlaybackScope}) {
  const [draft,setDraft]=useState(()=>readScopedYoutubePlaybackDefaults(kidsScope));
  const [error,setError]=useState("");
  return <form className="yt-config" onSubmit={async event=>{event.preventDefault();try{if(kidsScope)await savePlayer(kidsScope,draft);else saveScopedYoutubePlaybackDefaults(draft,allowComments);onClose();}catch{setError("Could not save playback preferences.");}}}>
    <h2>Playback settings</h2><p>Defaults for this profile. You can still change quality{allowComments?" and comments":""} while watching.</p>
    <label style={{display:"flex",alignItems:"center",gap:8}}><input style={{width:"auto"}} type="checkbox" checked={draft.startFullscreen} onChange={event=>setDraft({...draft,startFullscreen:event.target.checked})}/> Start in fullscreen</label>
    <label>Default quality<select className="yt-button" value={draft.quality??"auto"} onChange={event=>setDraft({...draft,quality:event.target.value==="auto"?null:Number(event.target.value)})}><option value="auto">Auto</option>{youtubeDefaultHeights.map(height=><option key={height} value={height}>{height}p</option>)}</select></label>
    {allowComments&&<label style={{display:"flex",alignItems:"center",gap:8}}><input style={{width:"auto"}} type="checkbox" checked={draft.showComments} onChange={event=>setDraft({...draft,showComments:event.target.checked})}/> Show comments by default</label>}
    {error&&<p role="alert">{error}</p>}
    <div className="yt-actions"><button type="submit" className="yt-button">Save</button><button type="button" className="yt-button" onClick={onClose}>Cancel</button></div>
  </form>;
}
