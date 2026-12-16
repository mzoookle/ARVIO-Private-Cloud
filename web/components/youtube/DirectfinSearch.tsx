'use client';
import { savePlayer } from '@/lib/youtube/settingsCloud';
import { useEffect, useRef, useState } from 'react';
import { useAppPick } from '@/lib/store';
import { useYoutubeLibrary } from '@/lib/youtube/sync';
import { youtubeResumeStart } from '@/lib/youtube/playbackHistory';
import { directfinOwner } from '@/lib/youtube/directfinConfig';
import { readKidsDirectfinPlayerDefaults, saveKidsDirectfinPlayerDefaults, type DirectfinPlayerDefaults } from '@/lib/youtube/directfinFeatures';
import { Search, Settings } from 'lucide-react';
import { DirectfinYoutubeTransport, directfinDiagnosticMessage, type DirectfinSearchVideo } from '@/lib/youtube/directfinTransport';
import { DirectfinPlayer } from './DirectfinPlayer';
import { DirectfinAccountActions } from './DirectfinAccountActions';
import { remoteVideoId,accountHistoryIds,accountVideo,accountVideos,accountPlaylists,accountSubscriptions,accountPageSize,type AccountVideo,type AccountPlaylist,type AccountSubscription } from '@/lib/youtube/directfinAccount';
import './youtube.css';

/** Directfin search, playback and adult account library. */
type LibraryTab = 'History'|'Subscriptions'|'Feed'|'Playlists'|'Watch Later';
export function DirectfinYoutubeScreen({client,onConfigure,kids}:{client:DirectfinYoutubeTransport|null;onConfigure:()=>void;kids:boolean}) {
  const {auth,activeProfile,profiles}=useAppPick('auth','activeProfile','profiles');
  const [showDefaults,setShowDefaults]=useState(false);
  const [draft,setDraft]=useState(''),[query,setQuery]=useState(''),[attempt,setAttempt]=useState(0);
  const [tab,setTab]=useState<'Search'|LibraryTab>('Search');
  return <section className="screen yt-screen">
    <div className="yt-heading"><h1>YouTube</h1>{!kids&&<button className="yt-button yt-pill" onClick={onConfigure} aria-label="YouTube instance settings"><Settings size={18}/> Settings</button>}{kids&&client&&<button className="yt-button yt-pill" aria-expanded={showDefaults} onClick={()=>setShowDefaults(v=>!v)}><Settings size={18}/> Playback settings</button>}</div>
    {kids&&showDefaults&&activeProfile?.allowKidsYoutube===true&&<KidsPlaybackSettings account={auth?.userId} profile={activeProfile.id} owner={directfinOwner(activeProfile,profiles)} onClose={()=>setShowDefaults(false)}/>}
    {client&&<nav className="yt-actions yt-account-tabs" aria-label="YouTube library">{(kids?(['Search','History','Subscriptions'] as const):(['Search','History','Subscriptions','Feed','Playlists','Watch Later'] as const)).map(t=><button key={t} className="yt-button yt-pill" aria-pressed={tab===t} onClick={()=>setTab(t)}>{t}</button>)}</nav>}
    {(tab==='Search'||!client)?<><form className="yt-search" onSubmit={e=>{e.preventDefault();setQuery(draft.trim().slice(0,200));setAttempt(n=>n+1);}}><label><Search size={20}/><input aria-label="Search YouTube videos" value={draft} maxLength={200} onChange={e=>setDraft(e.target.value)} placeholder="Search YouTube videos"/></label><button className="yt-button yt-pill" type="submit" disabled={!client||!draft.trim()}>Search</button></form>
    <DirectfinSearch key={JSON.stringify([query,attempt])} client={client} query={query} onConfigure={kids?undefined:onConfigure}/></>:kids?(activeProfile&&activeProfile.allowKidsYoutube===true?<KidsLibrary key={tab} account={auth?.userId} profile={activeProfile.id} client={client} tab={tab}/>:null):<DirectfinLibrary key={tab} client={client} tab={tab}/>}
  </section>;
}
export function DirectfinSearch({client,query,onConfigure,onRemember}:{client:DirectfinYoutubeTransport|null;query:string;onConfigure?:()=>void;onRemember?:(query:string)=>void}) {
  const term=query.trim().slice(0,200);
  if(!client)return <div className="yt-status"><p>No Directfin connection is configured for this profile.</p>{onConfigure&&<button className="yt-button" onClick={onConfigure}>Instance settings</button>}</div>;
  if(!term)return <p className="yt-status">Search for a video to get started.</p>;
  return <DirectfinQuery key={term} client={client} query={term} onRemember={onRemember}/>;
}
function DirectfinQuery({client,query,onRemember}:{client:DirectfinYoutubeTransport;query:string;onRemember?:(query:string)=>void}) {
  const [page,setPage]=useState(1),[retry,setRetry]=useState(0);
  return <DirectfinPage key={`${page}:${retry}`} client={client} query={query} page={page} onPage={setPage} onRetry={()=>setRetry(n=>n+1)} onRemember={onRemember}/>;
}
function DirectfinPage({client,query,page,onPage,onRetry,onRemember}:{client:DirectfinYoutubeTransport;query:string;page:number;onPage:(page:number)=>void;onRetry:()=>void;onRemember?:(query:string)=>void}) {
  const [videos,setVideos]=useState<DirectfinSearchVideo[]>([]),[loading,setLoading]=useState(true),[error,setError]=useState(''),[selected,setSelected]=useState<DirectfinSearchVideo|null>(null),[playing,setPlaying]=useState<DirectfinSearchVideo|null>(null);
  useEffect(()=>{
    const controller=new AbortController();
    const timer=setTimeout(()=>{void client.search(query,page,controller.signal).then(rows=>{if(!controller.signal.aborted)setVideos(rows);},error=>{if(!controller.signal.aborted)setError(directfinDiagnosticMessage(error,'Directfin search failed.'));}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});},260);
    return()=>{clearTimeout(timer);controller.abort();};
  },[client,query,page]);
  return <>
    {loading&&<p role="status">Loading…</p>}
    {error&&<div role="alert" className="yt-actions"><span>{error}</span><button className="yt-button" onClick={onRetry}>Retry</button></div>}
    {!loading&&!error&&!videos.length&&<p role="status">No videos to display.</p>}
    {!loading&&!error&&<div className="yt-grid">{videos.map(video=><article className="yt-card" key={video.id}>
      <button type="button" className="yt-card-play" aria-label={`Play ${video.title}`} onClick={()=>{onRemember?.(query);setPlaying(video);}}><DirectfinThumbnail client={client} id={video.id}/><strong>{video.title}</strong><small className="yt-author">{video.author}</small></button>
      <div className="yt-actions"><button className="yt-button yt-pill" onClick={()=>{onRemember?.(query);setSelected(video);}}>Details</button></div>
    </article>)}</div>}
    {!loading&&(page>1||videos.length>0)&&<div className="yt-actions"><button className="yt-button yt-pill" disabled={page<=1} onClick={()=>onPage(page-1)}>Previous</button><span aria-live="polite">{page}</span><button className="yt-button yt-pill" disabled={!!error||!videos.length||page>=100} onClick={()=>onPage(page+1)}>Next</button></div>}
    {selected&&<DirectfinDetails key={selected.id} client={client} video={selected} onClose={()=>setSelected(null)} onPlay={()=>{setSelected(null);setPlaying(selected);}}/>}
    {playing&&<DirectfinPlayer key={playing.id} client={client} video={playing} onClose={()=>setPlaying(null)}/>}
  </>;
}
function DirectfinThumbnail({client,id}:{client:DirectfinYoutubeTransport;id:string}) {
  const host=useRef<HTMLDivElement>(null);const [visible,setVisible]=useState(false),[src,setSrc]=useState('');
  useEffect(()=>{
    if(!host.current)return;
    if(typeof IntersectionObserver==='undefined'){setVisible(true);return;}
    const observer=new IntersectionObserver(entries=>{if(entries.some(e=>e.isIntersecting)){setVisible(true);observer.disconnect();}},{rootMargin:'100px'});
    observer.observe(host.current);return()=>observer.disconnect();
  },[]);
  useEffect(()=>{
    if(!visible)return;
    const controller=new AbortController();let objectUrl='';
    setSrc('');
    void client.thumbnail(id,controller.signal).then(blob=>{if(!controller.signal.aborted){objectUrl=URL.createObjectURL(blob);setSrc(objectUrl);}},()=>{});
    return()=>{controller.abort();if(objectUrl)URL.revokeObjectURL(objectUrl);};
  },[client,id,visible]);
  return <div ref={host} className="yt-thumbnail">{src&&<img src={src} alt="" decoding="async"/>}</div>;
}
function DirectfinDetails({client,video,onClose,onPlay}:{client:DirectfinYoutubeTransport;video:DirectfinSearchVideo;onClose:()=>void;onPlay:()=>void}) {
  const dialog=useRef<HTMLDialogElement>(null);const [description,setDescription]=useState(''),[loading,setLoading]=useState(true),[error,setError]=useState('');
  useEffect(()=>{
    const element=dialog.current,previous=document.activeElement;
    element?.showModal();
    return()=>{element?.close();if(previous instanceof HTMLElement&&previous.isConnected)previous.focus();};
  },[]);
  useEffect(()=>{
    const controller=new AbortController();
    void client.videoMetadata(video.id,controller.signal).then(value=>{
      if(controller.signal.aborted)return;
      const row=value&&typeof value==='object'?value as Record<string,unknown>:{};
      if(row.videoId!==video.id)throw Error('Unexpected video metadata');
      setDescription(typeof row.description==='string'?row.description.slice(0,12000):'');
    }).catch(error=>{if(!controller.signal.aborted)setError(directfinDiagnosticMessage(error,'Could not load video details.'));}).finally(()=>{if(!controller.signal.aborted)setLoading(false);});
    return()=>controller.abort();
  },[client,video.id]);
  return <dialog ref={dialog} className="yt-dialog" aria-label="Video details" onCancel={e=>{e.preventDefault();onClose();}}><div className="yt-dialog-content"><div className="yt-heading"><h2>{video.title}</h2><button className="yt-button" autoFocus onClick={onClose}>Close</button></div><p>{video.author}</p>{loading&&<p role="status">Loading…</p>}{error&&<p role="alert">{error}</p>}{description&&<div className="yt-description yt-directfin-description" tabIndex={0} aria-label="Video description">{description}</div>}<div className="yt-actions"><button className="yt-button yt-pill" onClick={onPlay}>Play</button></div><DirectfinAccountActions client={client} video={video}/></div></dialog>;
}

/** Mounted only for an adult profile; all reads/writes are cancelled on scope change. */
function DirectfinLibrary({client,tab}:{client:DirectfinYoutubeTransport;tab:LibraryTab}) {
  const [page,setPage]=useState(1),[revision,refresh]=useState(0),[listId,setListId]=useState(''),[title,setTitle]=useState('');
  const [videos,setVideos]=useState<AccountVideo[]>([]),[lists,setLists]=useState<AccountPlaylist[]>([]),[subs,setSubs]=useState<AccountSubscription[]>([]),[more,setMore]=useState(false);
  const [loading,setLoading]=useState(true),[busy,setBusy]=useState(false),[error,setError]=useState(''),[notice,setNotice]=useState('');
  const [selected,setSelected]=useState<AccountVideo|null>(null),[playing,setPlaying]=useState<AccountVideo|null>(null);
  const life=useRef<AbortController|null>(null);
  useEffect(()=>{const c=new AbortController();life.current=c;return()=>{c.abort();life.current=null;};},[client,tab]);
  useEffect(()=>{
    const c=new AbortController();setLoading(true);setError('');setVideos([]);setLists([]);setSubs([]);setMore(false);
    void (async()=>{
      if(tab==='History'){
        const raw=await client.accountHistory(page,c.signal);const ids=accountHistoryIds(raw);
        if(c.signal.aborted)return;setMore(Array.isArray(raw)&&raw.length===accountPageSize);
        // Display every admitted ID immediately, even if metadata is unavailable.
        setVideos(ids.map(id=>({id,title:id,author:''})));setLoading(false);
        let next=0;const workers=Array.from({length:Math.min(3,ids.length)},async()=>{while(next<ids.length&&!c.signal.aborted){const id=ids[next++];try{const meta=accountVideo(await client.videoMetadata(id,c.signal));if(meta?.id===id&&!c.signal.aborted)setVideos(v=>v.map(row=>row.id===id?meta:row));}catch{/* A missing video remains removable from history. */}}});await Promise.all(workers);
      }else if(tab==='Subscriptions'){
        const rows=accountSubscriptions(await client.accountSubscriptions(c.signal));if(!c.signal.aborted)setSubs(rows);
      }else if(tab==='Feed'){
        const raw=await client.accountFeed(page,c.signal),rows=accountVideos(raw);if(!c.signal.aborted){setVideos(rows);const all=(raw as {videos?:unknown[]})?.videos;setMore(Array.isArray(all)&&all.length===accountPageSize);}
      }else if(tab==='Watch Later'){
        const rows=accountVideos(await client.accountWatchLater(c.signal));if(!c.signal.aborted)setVideos(rows);
      }else{
        const rows=accountPlaylists(await client.accountPlaylists(c.signal));if(c.signal.aborted)return;setLists(rows);
        if(listId&&rows.some(p=>p.id===listId)){const items=accountVideos(await client.accountPlaylist(listId,c.signal));if(!c.signal.aborted)setVideos(items);}
        else if(listId)setListId('');
      }
    })().catch(e=>{if(!c.signal.aborted)setError(directfinDiagnosticMessage(e,'Could not load Directfin library.'));}).finally(()=>{if(!c.signal.aborted)setLoading(false);});
    return()=>c.abort();
  },[client,tab,page,listId,revision]);
  function mutate(run:(s:AbortSignal)=>Promise<unknown>,message:string,after?:()=>void){
    const c=life.current;if(!c||c.signal.aborted||busy)return;setBusy(true);setError('');setNotice('');
    void Promise.resolve().then(()=>run(c.signal)).then(()=>{if(!c.signal.aborted){after?.();setNotice(message);refresh(v=>v+1);}},e=>{if(!c.signal.aborted)setError(directfinDiagnosticMessage(e,'Library operation failed. Refresh before retrying.'));}).finally(()=>{if(!c.signal.aborted)setBusy(false);});
  }
  const current=lists.find(p=>p.id===listId);
  return <div className="yt-account-library">
    <div className="yt-heading"><h2>{tab}</h2><div className="yt-actions"><button className="yt-button yt-pill" disabled={busy} onClick={()=>refresh(v=>v+1)}>Refresh</button>{tab==='History'&&<button className="yt-button yt-pill" disabled={busy||loading} onClick={()=>{if(window.confirm('Clear this Directfin account’s shared history on all clients?'))mutate(s=>client.accountHistoryClear(s),'History cleared.',()=>setPage(1));}}>Clear history</button>}</div></div>
    {tab==='Playlists'&&<><form className="yt-actions" onSubmit={e=>{e.preventDefault();mutate(s=>client.accountPlaylistCreate(title,s),'Playlist created.',()=>setTitle(''));}}><label>New playlist <input value={title} onChange={e=>setTitle(e.target.value)} maxLength={200}/></label><button className="yt-button yt-pill" disabled={busy||!title.trim()}>Create</button></form>
      <div className="yt-actions"><label>Playlist <select value={listId} disabled={busy} onChange={e=>setListId(e.target.value)}><option value="">Select a playlist</option>{lists.map(p=><option key={p.id} value={p.id}>{p.title} ({p.count})</option>)}</select></label>{current&&<><button className="yt-button yt-pill" disabled={busy} onClick={()=>{const name=window.prompt('Rename playlist',current.title);if(name?.trim())mutate(s=>client.accountPlaylistRename(current.id,name,s),'Playlist renamed.');}}>Rename</button><button className="yt-button yt-pill" disabled={busy} onClick={()=>{if(window.confirm('Delete this shared playlist? Playlists containing local music cannot be deleted here.'))mutate(s=>client.accountPlaylistDelete(current.id,s),'Playlist deleted.',()=>setListId(''));}}>Delete</button></>}</div></>}
    {loading&&<p role="status">Loading {tab.toLowerCase()}…</p>}{error&&<p role="alert">{error}</p>}{notice&&<p role="status">{notice}</p>}
    {!loading&&!error&&tab==='Subscriptions'&&<div className="yt-account-subscriptions">{subs.map(sub=><div className="yt-actions" key={sub.id}><strong>{sub.title}</strong><button className="yt-button yt-pill" disabled={busy} onClick={()=>mutate(s=>client.accountSubscribe(sub.id,false,s),'Unsubscribed.')}>Unsubscribe</button></div>)}{!subs.length&&<p>No YouTube subscriptions.</p>}</div>}
    {!loading&&!error&&tab!=='Subscriptions'&&(tab!=='Playlists'||!!listId)&&<>{!videos.length&&<p>No videos to display.</p>}<div className="yt-grid">{videos.map((video,i)=><article className="yt-card" key={video.entryId??`${video.id}:${i}`}><button type="button" className="yt-card-play" aria-label={`Play ${video.title}`} onClick={()=>setPlaying(video)}><DirectfinThumbnail client={client} id={video.id}/><strong>{video.title}</strong><small className="yt-author">{video.author}</small></button><div className="yt-actions"><button className="yt-button yt-pill" onClick={()=>setSelected(video)}>Details</button>{tab==='History'&&<button className="yt-button yt-pill" disabled={busy} onClick={()=>mutate(s=>client.accountHistoryRemove(video.id,s),'Removed from history.')}>Remove</button>}{tab==='Watch Later'&&<button className="yt-button yt-pill" disabled={busy} onClick={()=>mutate(s=>client.accountWatchLaterSet(video.id,false,s),'Removed from Watch Later.')}>Remove</button>}{tab==='Playlists'&&video.entryId&&<button className="yt-button yt-pill" disabled={busy} onClick={()=>{if(video.entryId)mutate(s=>client.accountPlaylistRemove(listId,video.entryId!,s),'Removed from playlist.');}}>Remove</button>}</div></article>)}</div></>}
    {(tab==='History'||tab==='Feed')&&<div className="yt-actions"><button className="yt-button yt-pill" disabled={page<=1||loading||busy} onClick={()=>setPage(p=>p-1)}>Previous</button><span>{page}</span><button className="yt-button yt-pill" disabled={!more||loading||busy||page>=10000} onClick={()=>setPage(p=>p+1)}>Next</button></div>}
    {selected&&<DirectfinDetails key={selected.id} client={client} video={selected} onClose={()=>{setSelected(null);refresh(n=>n+1);}} onPlay={()=>{setPlaying(selected);setSelected(null);}}/>}
    {playing&&<DirectfinPlayer key={playing.id} client={client} video={playing} onClose={()=>{setPlaying(null);refresh(n=>n+1);}}/>}
  </div>;
}

function KidsLibrary({account,profile,client,tab}:{account?:string;profile:string;client:DirectfinYoutubeTransport;tab:LibraryTab}){
  const {library,ready,busy,error,edit}=useYoutubeLibrary(account,profile);
  const [playing,setPlaying]=useState<DirectfinSearchVideo|null>(null),[selected,setSelected]=useState<DirectfinSearchVideo|null>(null);
  const history=library.history.filter(v=>remoteVideoId(v.id));
  return <><p className="yt-status">{account?'Synced with this kids profile through ARVIO Cloud, not Directfin.':'Saved on this browser for this kids profile.'}</p>{error&&<p role="alert">{error}</p>}{!ready&&!error&&<p role="status">Loading YouTube library…</p>}
    {tab==='History'&&<><div className="yt-actions"><h2>History</h2><button className="yt-button yt-pill" disabled={!ready||busy||!library.history.length} onClick={()=>{if(window.confirm(account?'Clear history for this kids profile on all ARVIO devices?':'Clear history for this kids profile?'))void edit('history',lib=>({...lib,history:[]}));}}>Clear history</button></div>
    {ready&&!history.length&&<p>No watched videos yet.</p>}
    <div className="yt-grid">{history.map(video=>{const position=youtubeResumeStart(video)/1000;return <article className="yt-card" key={video.id}><button className="yt-card-play" onClick={()=>setPlaying(video)}><DirectfinThumbnail client={client} id={video.id}/><strong>{video.title}</strong><small className="yt-author">{video.author}</small>{position>=5&&<small>Resume: {Math.floor(position/60)}:{String(Math.floor(position%60)).padStart(2,'0')}</small>}</button><div className="yt-actions"><button className="yt-button yt-pill" onClick={()=>setSelected(video)}>Details</button><button className="yt-button yt-pill" disabled={!ready||busy} onClick={()=>void edit('history',lib=>({...lib,history:lib.history.filter(v=>v.id!==video.id)}))}>Remove</button></div></article>;})}</div></>}
    {tab==='Subscriptions'&&<><h2>Subscriptions</h2>{ready&&!library.subscriptions.length&&<p>Open video Details to subscribe to a channel.</p>}{library.subscriptions.map(s=><div className="yt-actions" key={s.id}><strong>{s.name||s.id}</strong><button className="yt-button yt-pill" disabled={!ready||busy} onClick={()=>void edit('subscriptions',lib=>({...lib,subscriptions:lib.subscriptions.filter(c=>c.id!==s.id)}))}>Unsubscribe</button></div>)}</>}
    {selected&&<DirectfinDetails key={selected.id} client={client} video={selected} onClose={()=>setSelected(null)} onPlay={()=>{setSelected(null);setPlaying(selected);}}/>}
    {playing&&<DirectfinPlayer key={playing.id} client={client} video={playing} onClose={()=>setPlaying(null)}/>}
  </>;
}

function KidsPlaybackSettings({account,profile,owner,onClose}:{account?:string;profile:string;owner?:string;onClose:()=>void}) {
  const [draft,setDraft]=useState(()=>readKidsDirectfinPlayerDefaults(account,profile,owner)),[error,setError]=useState('');
  return <form className="yt-config" onSubmit={async e=>{e.preventDefault();try{await savePlayer({account,profile},{quality:draft.height},draft);onClose();}catch{setError('Could not save playback settings.');}}}>
    <h2>Playback settings</h2><p>Defaults for this kids profile on this browser. SponsorBlock policy is inherited from an adult.</p>
    <label>Preferred quality<select className="yt-button" value={draft.height??'auto'} onChange={e=>setDraft(v=>({...v,height:e.target.value==='auto'?null:Number(e.target.value)}))}><option value="auto">Auto</option>{[2160,1440,1080,720,480,360,240,144].map(q=><option key={q} value={q}>{q}p</option>)}</select></label>
    <label>Preferred codec<select className="yt-button" value={draft.codec} onChange={e=>setDraft(v=>({...v,codec:e.target.value as DirectfinPlayerDefaults['codec']}))}>{['auto','H.264','VP9','AV1'].map(c=><option key={c} value={c}>{c}</option>)}</select></label>
    <label>Preferred caption language (optional language code, e.g. en)<input value={draft.caption} maxLength={48} pattern="[a-zA-Z]{2,8}(-[a-zA-Z0-9]{1,8})*" onChange={e=>setDraft(v=>({...v,caption:e.target.value}))}/></label>
    {error&&<p role="alert">{error}</p>}<div className="yt-actions"><button className="yt-button yt-pill" type="submit">Save</button><button className="yt-button yt-pill" type="button" onClick={onClose}>Cancel</button></div>
  </form>;
}
