'use client';
import {useEffect,useRef,useState} from 'react';
import {useAppPick} from '@/lib/store';
import {directfinDiagnosticMessage,type DirectfinSearchVideo,type DirectfinYoutubeTransport} from '@/lib/youtube/directfinTransport';
import {accountPlaylists,accountSubscriptions,accountVideos,accountRecord,remoteChannelId,type AccountPlaylist} from '@/lib/youtube/directfinAccount';

/** The caller's profile/connection key unmounts this panel on identity change. */
export function DirectfinAccountActions({client,video}:{client:DirectfinYoutubeTransport;video:DirectfinSearchVideo}) {
  const {activeProfile}=useAppPick('activeProfile');
  if(!activeProfile||activeProfile.isKidsProfile)return null;
  return <AdultActions key={JSON.stringify([activeProfile.id,video.id])} client={client} video={video}/>;
}
function AdultActions({client,video}:{client:DirectfinYoutubeTransport;video:DirectfinSearchVideo}) {
  const [open,setOpen]=useState(false),[ready,setReady]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
  const [lists,setLists]=useState<AccountPlaylist[]>([]),[playlist,setPlaylist]=useState(''),[channel,setChannel]=useState(''),[subscribed,setSubscribed]=useState(false),[later,setLater]=useState(false);
  const life=useRef<AbortController|null>(null);
  useEffect(()=>{const c=new AbortController();life.current=c;return()=>{c.abort();life.current=null;};},[client,video.id]);
  useEffect(()=>{
    if(!open)return;
    const c=new AbortController();setReady(false);setError('');setNotice('');
    void (async()=>{
      // Sequential account reads leave room for playback progress and other clients.
      const meta=accountRecord(await client.videoMetadata(video.id,c.signal));
      const id=meta.videoId===video.id&&remoteChannelId(meta.authorId)?meta.authorId:'';
      const subs=accountSubscriptions(await client.accountSubscriptions(c.signal));
      const pl=accountPlaylists(await client.accountPlaylists(c.signal));
      const watch=accountVideos(await client.accountWatchLater(c.signal));
      if(c.signal.aborted)return;
      setChannel(id);setSubscribed(subs.some(x=>x.id===id));setLists(pl);setPlaylist(pl[0]?.id??'');setLater(watch.some(x=>x.id===video.id));setReady(true);
    })().catch(e=>{if(!c.signal.aborted)setError(directfinDiagnosticMessage(e,'Account actions unavailable. Enable browser account access on Directfin.'));});
    return()=>c.abort();
  },[client,video.id,open]);
  function mutate(run:(signal:AbortSignal)=>Promise<unknown>,done:()=>void,message:string){
    const c=life.current;if(!c||c.signal.aborted||busy||!ready)return;setBusy(true);setError('');setNotice('');
    void Promise.resolve().then(()=>run(c.signal)).then(()=>{if(!c.signal.aborted){done();setNotice(message);}},e=>{if(!c.signal.aborted)setError(directfinDiagnosticMessage(e,'Account operation failed.'));}).finally(()=>{if(!c.signal.aborted)setBusy(false);});
  }
  return <div className="yt-account-actions"><button className="yt-button yt-pill" type="button" aria-expanded={open} disabled={busy} onClick={()=>setOpen(v=>!v)}>Library actions</button>
    {open&&<div className="yt-actions">
      {!ready&&!error&&<span role="status">Loading account actions…</span>}
      {ready&&<><button className="yt-button yt-pill" disabled={busy||!channel} onClick={()=>mutate(s=>client.accountSubscribe(channel,!subscribed,s),()=>setSubscribed(v=>!v),subscribed?'Unsubscribed.':'Subscribed.')}>{subscribed?'Unsubscribe':'Subscribe'}</button>
      <button className="yt-button yt-pill" disabled={busy} onClick={()=>mutate(s=>client.accountWatchLaterSet(video.id,!later,s),()=>setLater(v=>!v),later?'Removed from Watch Later.':'Added to Watch Later.')}>{later?'Remove from Watch Later':'Watch Later'}</button>
      {lists.length>0?<><label>Playlist <select value={playlist} disabled={busy} onChange={e=>setPlaylist(e.target.value)}>{lists.map(p=><option key={p.id} value={p.id}>{p.title}</option>)}</select></label><button className="yt-button yt-pill" disabled={busy||!playlist} onClick={()=>mutate(s=>client.accountPlaylistAdd(playlist,video.id,s),()=>{},'Added to playlist.')}>Add to playlist</button></>:<span>Create a playlist in your YouTube library first.</span>}</>}
      {error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
    </div>}
  </div>;
}
