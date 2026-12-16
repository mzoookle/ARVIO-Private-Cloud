"use client";
import { useEffect, useMemo, useRef, useState } from "react";
import { ExternalLink, Search, Settings } from "lucide-react";
import { useAppPick } from "@/lib/store";
import { useSyncedYoutubeOrigin, useYoutubeLibrary } from "@/lib/youtube/sync";
import { requestSourceSettings } from "@/lib/sourceSetup";
import { useDirectfinPreference } from "@/lib/youtube/directfinPreference";
import { DirectfinYoutubeScreen } from "./DirectfinSearch";
import { canProfileOpenYoutube } from "@/lib/youtube/access";
import { InvidiousYoutubeProvider, type YoutubeVideo } from "@/lib/youtube/provider";
import { toggleVideo, type YoutubeChannel } from "@/lib/youtube/library";
import { loadSubscriptionFeed } from "@/lib/youtube/feed";
import { YoutubeWebPlayer } from "./YoutubeWebPlayer";
import { YoutubeSponsorSettings } from "./YoutubeSponsorSettings";
import { YoutubePlaybackDefaults } from "./YoutubePlaybackDefaults";
import { saveYoutubeCheckpoint } from "@/lib/youtube/sync";
import { youtubeResumeStart } from "@/lib/youtube/playbackHistory";
import "./youtube.css";

type Tab = "Search" | "Latest uploads" | "Subscriptions" | "History" | "Playlists";
type Details = Awaited<ReturnType<InvidiousYoutubeProvider["details"]>>;
export function YoutubeScreen() {
  const { auth, activeProfile, profiles, setSection } = useAppPick("auth", "activeProfile", "profiles", "setSection");
  const directfin=useDirectfinPreference(auth?.userId,activeProfile,profiles);
  const config = useSyncedYoutubeOrigin(auth?.userId,directfin.ownerId);
  if (!activeProfile || !canProfileOpenYoutube(activeProfile)) return null;
  if (directfin.preference.backend==='directfin') return <DirectfinYoutubeScreen key={JSON.stringify([auth?.userId,activeProfile.id,directfin.ownerId,directfin.revision])} client={directfin.client} kids={activeProfile.isKidsProfile===true} onConfigure={()=>{requestSourceSettings("youtube");setSection("settings");}}/>;
  if (!config.ready) return <section className="screen yt-screen">Loading YouTube configuration…</section>;
  return <YoutubeView key={`${auth?.userId??"guest"}:${activeProfile.id}:${config.origin}`} origin={config.origin} configError={config.error} accountId={auth?.userId} profileId={activeProfile.id} kids={activeProfile.isKidsProfile===true} leave={()=>{requestSourceSettings("youtube");setSection("settings");}} />;
}
function YoutubeView({origin,configError,accountId,profileId,kids,leave}:{origin:string;configError?:string;accountId?:string;profileId:string;kids:boolean;leave:()=>void}) {
  const {library,ready,error:syncError,busy,edit}=useYoutubeLibrary(accountId,profileId);
  const [error,setError]=useState("");
  const [tab,setTab]=useState<Tab>("Search");
  const [input,setInput]=useState("");
  const [query,setQuery]=useState("");
  const [page,setPage]=useState(1);
  const [refresh,setRefresh]=useState(0);
  const [results,setResults]=useState<YoutubeVideo[]>([]);
  const [loading,setLoading]=useState(false);
  const [failed,setFailed]=useState(0);
  const [channel,setChannel]=useState<YoutubeChannel|null>(null);
  const [continuation,setContinuation]=useState<string|undefined>();
  const [playlistId,setPlaylistId]=useState("later");
  const [name,setName]=useState("");
  const [confirm,setConfirm]=useState<"history"|"playlist"|null>(null);
  const [selected,setSelected]=useState<YoutubeVideo|null>(null);
  const [playing,setPlaying]=useState<YoutubeVideo|null>(null);
  const [settingsPanel,setSettingsPanel]=useState<"playback"|"categories"|null>(null);
  const [checkpointError,setCheckpointError]=useState(false);
  const [details,setDetails]=useState<Details|null>(null);
  const [detailError,setDetailError]=useState("");
  const [detailAttempt,setDetailAttempt]=useState(0);
  const dialogRef=useRef<HTMLDialogElement>(null);
  const provider=useMemo(()=>origin?new InvidiousYoutubeProvider(origin):null,[origin]);
  // Only changes to channel IDs trigger automatic feed refresh, not each Cloud poll.
  const subKey=library.subscriptions.map(c=>c.id).join(",");
  const moreRequest=useRef<AbortController|null>(null);
  useEffect(()=>{
    moreRequest.current?.abort();moreRequest.current=null;
    setResults([]);setContinuation(undefined);setFailed(0);setError("");setLoading(false);
    if (!provider || (tab!=="Search" && tab!=="Latest uploads" && !(tab==="Subscriptions" && channel))) return;
    if (tab==="Search" && !query) return;
    const c=new AbortController();setLoading(true);
    const done=()=>{if(!c.signal.aborted)setLoading(false);};
    const fail=()=>{if(!c.signal.aborted)setError("Invidious request failed. Check HTTPS, CORS, the API routes and instance availability.");};
    if (tab==="Latest uploads") {
      const channels=subKey?subKey.split(",").map(id=>({id,name:""})):[];
      void loadSubscriptionFeed(channels,(id,signal)=>provider.channelVideos(id,undefined,signal),c.signal,(videos,failures)=>{setResults(videos);setFailed(failures);}).then(done,()=>{fail();done();});
    } else if (tab==="Subscriptions" && channel) {
      void provider.channelVideos(channel.id,undefined,c.signal).then(result=>{if(!c.signal.aborted){setResults(result.videos);setContinuation(result.continuation);}},fail).finally(done);
    } else {
      void provider.search(query,page,c.signal).then(videos=>{if(!c.signal.aborted)setResults(videos);},fail).finally(done);
    }
    return ()=>{c.abort();moreRequest.current?.abort();};
  },[provider,tab,query,page,refresh,channel?.id,tab==="Latest uploads"?subKey:""]);
  useEffect(()=>{
    setDetails(null);setDetailError("");
    if(!selected || !provider)return;
    const c=new AbortController();
    void provider.details(selected,c.signal).then(result=>{if(!c.signal.aborted)setDetails(result);},()=>{if(!c.signal.aborted)setDetailError("Could not load video details.");});
    return ()=>c.abort();
  },[selected,provider,detailAttempt]);
  // A modal dialog uses the browser top layer, outside the app's stacking contexts.
  useEffect(()=>{
    const dialog=dialogRef.current;
    if(!selected||!provider||!dialog)return;
    if(!dialog.open)dialog.showModal();
    return ()=>{if(dialog.open)dialog.close();};
  },[selected,provider]);
  async function loadMoreChannel() {
    if(!provider||!channel||!continuation||loading)return;
    moreRequest.current?.abort();const c=new AbortController();moreRequest.current=c;setLoading(true);
    try {const next=await provider.channelVideos(channel.id,continuation,c.signal);if(!c.signal.aborted){setResults(old=>Array.from(new Map([...old,...next.videos].map(v=>[v.id,v])).values()).slice(0,1000));setContinuation(next.continuation===continuation?undefined:next.continuation);}}
    catch {if(!c.signal.aborted)setError("Could not load more channel videos.");}
    finally {if(!c.signal.aborted)setLoading(false);}
  }
  function open(video:YoutubeVideo){setSelected(video);setDetails(null);setDetailError("");}
  function close(){if(dialogRef.current?.open)dialogRef.current.close();setSelected(null);}
  function browse(c:YoutubeChannel){close();setChannel(c);setTab("Subscriptions");}
  const chosen=library.playlists.find(p=>p.id===playlistId);
  const list=tab==="History"?library.history:tab==="Playlists"?playlistId==="later"?library.watchLater:chosen?.videos??[]:results;
  const shownVideo=details?.video??selected;
  const historyById=useMemo(()=>new Map(library.history.map(v=>[v.id,v])),[library.history]);
  function resumeLabel(video:YoutubeVideo) {
    const seconds=Math.floor(youtubeResumeStart(historyById.get(video.id))/1000);
    if(video.live||seconds<5)return null;
    const minutes=Math.floor(seconds/60);
    const label=minutes>=60?`${Math.floor(minutes/60)}:${String(minutes%60).padStart(2,"0")}:${String(seconds%60).padStart(2,"0")}`:`${minutes}:${String(seconds%60).padStart(2,"0")}`;
    return `Resume: ${label}`;
  }
  const isSubscribed=(v:YoutubeVideo)=>library.subscriptions.some(c=>c.id===v.authorId);
  function toggleSubscription(c:YoutubeChannel){void edit("subscriptions",lib=>({...lib,subscriptions:lib.subscriptions.some(s=>s.id===c.id)?lib.subscriptions.filter(s=>s.id!==c.id):lib.subscriptions.length<200?[...lib.subscriptions,c]:lib.subscriptions}));}
  return <section className="screen yt-screen" aria-label="YouTube">
    {configError&&<p role="alert">{configError}</p>}
    {!origin ? <div className="yt-config"><p>{kids?"YouTube has not been configured by an adult.":"Configure Invidious in ARVIO Settings to enable YouTube."}</p>{!kids&&<button type="button" className="yt-button" onClick={leave}>Open ARVIO settings</button>}</div>:<>
      <p className="yt-status yt-playback-note">Select a video to watch in ARVIO using proxied DASH or live HLS. Open Details to manage your library.</p>
      {checkpointError&&<p role="alert">A YouTube playback checkpoint could not be saved.</p>}
      <nav className="yt-actions" aria-label="YouTube library">{(["Search","Latest uploads","Subscriptions","History","Playlists"] as Tab[]).map(item=><button key={item} className="yt-button" aria-pressed={tab===item} onClick={()=>{close();setConfirm(null);setChannel(null);setSettingsPanel(null);setTab(item);}}>{item}</button>)}
        <button type="button" className="yt-button" aria-expanded={settingsPanel==="playback"} onClick={()=>{close();setSettingsPanel(v=>v==="playback"?null:"playback");}}><Settings size={18}/>Playback settings</button>
        {!kids&&<button type="button" className="yt-button" aria-expanded={settingsPanel==="categories"} onClick={()=>{close();setSettingsPanel(v=>v==="categories"?null:"categories");}}>SponsorBlock categories</button>}
      </nav>
      {settingsPanel==="playback"&&<YoutubePlaybackDefaults kidsScope={{account:accountId,profile:profileId,adult:!kids}} allowComments={!kids} onClose={()=>setSettingsPanel(null)}/>}
      {!kids&&settingsPanel==="categories"&&<YoutubeSponsorSettings accountId={accountId} profileId={profileId} onClose={()=>setSettingsPanel(null)}/>}
      {!ready&&<p className="yt-status">Loading personal library…</p>}{syncError&&<p role="alert">{syncError}</p>}
      {tab==="Search"&&<form className="yt-search" onSubmit={e=>{e.preventDefault();if(input.trim()){setQuery(input.trim());setPage(1);provider?.clearMetadataCache();setRefresh(n=>n+1);}}}><label><Search size={20}/><input type="search" value={input} maxLength={200} onChange={e=>setInput(e.target.value)} placeholder="Search YouTube videos" aria-label="Search YouTube videos"/></label><button className="yt-button" disabled={!input.trim()}>Search</button></form>}
      {tab==="Latest uploads"&&<div className="yt-actions"><h2>Latest uploads</h2><button className="yt-button" onClick={()=>{provider?.clearMetadataCache();setRefresh(n=>n+1);}}>Refresh feed</button>{failed>0&&<span>{failed} channel(s) unavailable</span>}{!library.subscriptions.length&&<span>Subscribe to channels to populate your feed.</span>}</div>}
      {tab==="Subscriptions"&&(channel?<div className="yt-actions"><button className="yt-button" onClick={()=>setChannel(null)}>All subscriptions</button><h2>{channel.name}</h2><button className="yt-button" disabled={!ready||busy} onClick={()=>toggleSubscription(channel)}>{library.subscriptions.some(c=>c.id===channel.id)?"Unsubscribe":"Subscribe"}</button></div>:<div className="yt-actions">{library.subscriptions.map(c=><button className="yt-button" key={c.id} onClick={()=>browse(c)}>{c.name||c.id}</button>)}{!library.subscriptions.length&&<p>No subscriptions yet. Open video details to subscribe.</p>}</div>)}
      {tab==="History"&&<div className="yt-actions"><h2>History</h2><button className="yt-button" disabled={!ready||busy||!library.history.length} onClick={()=>setConfirm("history")}>Clear history</button></div>}
      {tab==="Playlists"&&<><div className="yt-actions"><button className="yt-button" aria-pressed={playlistId==="later"} onClick={()=>{setConfirm(null);setPlaylistId("later");}}>Watch Later</button>{library.playlists.map(p=><button className="yt-button" key={p.id} aria-pressed={playlistId===p.id} onClick={()=>{setConfirm(null);setPlaylistId(p.id);}}>{p.name}</button>)}</div><form className="yt-actions" onSubmit={e=>{e.preventDefault();const label=name.trim().slice(0,80);if(label)void edit("playlists",lib=>lib.playlists.length>=20||lib.playlists.some(p=>p.name.toLowerCase()===label.toLowerCase())?lib:{...lib,playlists:[...lib.playlists,{id:crypto.randomUUID(),name:label,videos:[]}]});setName("");}}><input aria-label="New playlist name" maxLength={80} placeholder="New playlist name" value={name} onChange={e=>setName(e.target.value)}/><button className="yt-button" disabled={!ready||busy||!name.trim()}>Create playlist</button>{chosen&&<button className="yt-button" type="button" disabled={busy} onClick={()=>setConfirm("playlist")}>Delete playlist</button>}</form></>}
      {confirm&&<div className="yt-config" role="alert"><strong>{confirm==="history"?"Clear all YouTube history?":`Delete ${chosen?.name??"playlist"}?`}</strong><div className="yt-actions"><button className="yt-button" disabled={busy} onClick={()=>{if(confirm==="history")void edit("history",lib=>({...lib,history:[]}));else if(chosen){void edit("playlists",lib=>({...lib,playlists:lib.playlists.filter(p=>p.id!==chosen.id)}));setPlaylistId("later");}setConfirm(null);}}>Confirm</button><button className="yt-button" onClick={()=>setConfirm(null)}>Cancel</button></div></div>}
      {loading&&<p className="yt-status" aria-live="polite">Loading videos…</p>}{error&&<p role="alert">{error} <button className="yt-button" onClick={()=>{provider?.clearMetadataCache();setRefresh(n=>n+1);}}>Retry</button></p>}
      {provider&&<div className="yt-grid">{list.map(video=><article className="yt-card" key={video.id}>
        <a className="yt-card-play" href={provider.watchUrl(video)} target="_blank" rel="noopener noreferrer" aria-label={`Play ${video.title}`} onClick={e=>{if(!e.ctrlKey&&!e.metaKey&&!e.shiftKey&&!e.altKey){e.preventDefault();setPlaying(video);}}}><div className="yt-thumbnail"><img src={provider.thumbnail(video)} alt="" loading="lazy" referrerPolicy="no-referrer" decoding="async" onLoad={e=>{e.currentTarget.style.visibility="visible";}} onError={e=>{e.currentTarget.style.visibility="hidden";}}/>{video.live?<span>LIVE</span>:video.durationSeconds!==null&&<span>{Math.floor(video.durationSeconds/60)}:{String(video.durationSeconds%60).padStart(2,"0")}</span>}</div><strong>{video.title}</strong><span className="yt-watch-label">Play in ARVIO</span></a><div className="yt-author">{video.author}</div>{resumeLabel(video)&&<span className="yt-resume">{resumeLabel(video)}</span>}<div className="yt-actions"><button className="yt-button" onClick={()=>open(video)}>Details</button>{(tab==="History"||tab==="Playlists")&&<button className="yt-button" disabled={!ready||busy} onClick={()=>{if(tab==="History")void edit("history",lib=>({...lib,history:lib.history.filter(v=>v.id!==video.id)}));else if(playlistId==="later")void edit("watchLater",lib=>({...lib,watchLater:lib.watchLater.filter(v=>v.id!==video.id)}));else void edit("playlists",lib=>({...lib,playlists:lib.playlists.map(p=>p.id===playlistId?{...p,videos:p.videos.filter(v=>v.id!==video.id)}:p)}));}}>Remove</button>}</div>
      </article>)}</div>}
      {!loading&&!error&&!list.length&&!(tab==="Subscriptions"&&!channel)&&<p className="yt-status">{tab==="Search"&&!query?"Search for a video to get started.":"No videos to display."}</p>}
      {tab==="Search"&&query&&<div className="yt-actions"><button className="yt-button" disabled={loading||page<=1} onClick={()=>setPage(n=>n-1)}>Previous</button><span>Page {page}</span><button className="yt-button" disabled={loading||page>=100||!results.length} onClick={()=>setPage(n=>n+1)}>Next</button></div>}
      {tab==="Subscriptions"&&channel&&continuation&&<button className="yt-button" disabled={loading} onClick={()=>void loadMoreChannel()}>Load more</button>}
      {selected&&shownVideo&&provider&&<dialog ref={dialogRef} className="yt-dialog" aria-label={shownVideo.title} onCancel={e=>{e.preventDefault();close();}} onKeyDown={e=>{if(e.key==="Escape"){e.preventDefault();e.stopPropagation();close();}}}>
        <div className="yt-dialog-content"><header className="yt-heading"><h2>{shownVideo.title}</h2><button className="yt-button" autoFocus onClick={close}>Close</button></header>
          <img className="yt-detail-thumbnail" src={provider.thumbnail(shownVideo)} alt="" decoding="async" referrerPolicy="no-referrer" onError={e=>{e.currentTarget.style.visibility="hidden";}} onLoad={e=>{e.currentTarget.style.visibility="visible";}}/>
          <div className="yt-actions"><button className="yt-button yt-primary" onClick={()=>{close();setPlaying(shownVideo);}}>Play in ARVIO</button><a className="yt-button" href={provider.watchUrl(shownVideo)} target="_blank" rel="noopener noreferrer"><ExternalLink size={16}/>Open in Invidious</a><a className="yt-button" target="_blank" rel="noopener noreferrer" href={`https://www.youtube.com/watch?v=${shownVideo.id}`}><ExternalLink size={16}/>Open on YouTube</a></div>
          <p className="yt-status">{accountId?"Native VOD playback syncs history and resume; live and external playback do not.":"Native VOD playback saves history and resume on this browser."}</p>
          {resumeLabel(shownVideo)&&<span className="yt-resume">{resumeLabel(shownVideo)}</span>}
          {!details&&!detailError&&<p className="yt-status">Loading video details…</p>}{detailError&&<p role="alert">{detailError} <button className="yt-button" onClick={()=>{provider.clearMetadataCache();setDetailAttempt(n=>n+1);}}>Retry details</button></p>}
          {shownVideo.authorId&&<div className="yt-actions"><button className="yt-button" onClick={()=>browse({id:shownVideo.authorId!,name:shownVideo.author})}>{shownVideo.author||"Browse channel"}</button><button className="yt-button" disabled={!ready||busy} onClick={()=>toggleSubscription({id:shownVideo.authorId!,name:shownVideo.author})}>{isSubscribed(shownVideo)?"Unsubscribe":"Subscribe"}</button></div>}
          <div className="yt-actions"><button className="yt-button" disabled={!ready||busy} onClick={()=>void edit("watchLater",lib=>({...lib,watchLater:toggleVideo(lib.watchLater,shownVideo)}))}>{library.watchLater.some(v=>v.id===shownVideo.id)?"Remove from Watch Later":"Watch Later"}</button>{library.playlists.map(p=><button className="yt-button" key={p.id} disabled={!ready||busy} onClick={()=>void edit("playlists",lib=>({...lib,playlists:lib.playlists.map(item=>item.id===p.id?{...item,videos:toggleVideo(item.videos,shownVideo)}:item)}))}>{p.videos.some(v=>v.id===shownVideo.id)?"Remove from":"Add to"} {p.name}</button>)}</div>
          {details?.description&&<p className="yt-description">{details.description}</p>}{syncError&&<p role="alert">{syncError}</p>}
        </div>
      </dialog>}
      {playing&&provider&&(playing.live||ready||syncError)&&<YoutubeWebPlayer key={playing.id} provider={provider} origin={origin} video={playing} accountId={accountId} profileId={profileId} kids={kids}
        historyAvailable={ready&&!syncError} initialPositionMs={youtubeResumeStart(historyById.get(playing.id))}
        onCheckpoint={async(sample,first)=>{const ok=await saveYoutubeCheckpoint(accountId,profileId,playing,sample,first);setCheckpointError(!ok);return ok;}} onClose={()=>setPlaying(null)}/>}
      {playing&&!playing.live&&!ready&&!syncError&&<div className="yt-actions" role="status">Loading playback history… <button className="yt-button" onClick={()=>setPlaying(null)}>Cancel</button></div>}
    </>}
  </section>;
}
