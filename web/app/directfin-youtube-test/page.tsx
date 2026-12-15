'use client';

import { useEffect, useRef, useState } from 'react';
import { DirectfinYoutubeTransport, directfinDiagnosticMessage, countDirectfinMediaGrants, type DirectfinSearchVideo } from '../../lib/youtube/directfinTransport';

/** Temporary, isolated Phase 5a browser diagnostic; no application/profile state or server proxy. */
export default function DirectfinYoutubeTestPage() {
  const [origin,setOrigin] = useState('');
  const [key,setKey] = useState('');
  const [query,setQuery] = useState('');
  const [connected,setConnected] = useState(false);
  const [busy,setBusy] = useState(false);
  const [message,setMessage] = useState('');
  const [videos,setVideos] = useState<DirectfinSearchVideo[]>([]);
  const [image,setImage] = useState('');
  const connection = useRef<DirectfinYoutubeTransport | null>(null);
  const active = useRef<AbortController | null>(null);
  const blobUrl = useRef('');
  function clearImage() { if (blobUrl.current) URL.revokeObjectURL(blobUrl.current); blobUrl.current=''; setImage(''); }
  function disconnect() {
    active.current?.abort(); active.current=null; connection.current=null;
    setConnected(false); setKey(''); setBusy(false); setVideos([]); setMessage(''); clearImage();
  }
  useEffect(()=>()=>{active.current?.abort();connection.current=null;if(blobUrl.current) URL.revokeObjectURL(blobUrl.current);},[]);
  async function run(task:(signal:AbortSignal)=>Promise<void>, failure:string) {
    active.current?.abort(); const controller=new AbortController();active.current=controller;
    setBusy(true);setMessage('');
    try { await task(controller.signal); }
    catch (error) { if(!controller.signal.aborted) setMessage(directfinDiagnosticMessage(error, failure)); }
    finally { if(active.current===controller){active.current=null;setBusy(false);} }
  }
  function connect() {
    connection.current=null;setConnected(false);setVideos([]);clearImage();
    const entered=key;setKey('');
    void run(async signal=>{
      const candidate=new DirectfinYoutubeTransport(origin,entered);
      await candidate.testConnection(signal);
      if(signal.aborted)return;
      connection.current=candidate;setConnected(true);setMessage('Authenticated Directfin connection verified.');
    },'Connection failed. Check HTTPS, the personal key, remote video permission, CORS and the API listener.');
  }
  function search() {
    const client=connection.current;if(!client)return;
    setVideos([]);clearImage();
    void run(async signal=>{const results=await client.search(query,1,signal);if(!signal.aborted){setVideos(results);setMessage(`${results.length} remote video results.`);}},'Search failed. Check the Directfin API and upstream availability.');
  }
  function inspect(video:DirectfinSearchVideo) {
    const client=connection.current;if(!client)return;clearImage();
    void run(async signal=>{
      const metadata=await client.videoMetadata(video.id,signal);
      if(signal.aborted)return;
      const counts=countDirectfinMediaGrants(metadata,client.origin);
      const summary=`Validated grant URLs: ${counts.progressive} progressive, ${counts.adaptive} adaptive.`;
      setMessage(summary);
      try {
        const blob=await client.thumbnail(video.id,signal);if(signal.aborted)return;
        blobUrl.current=URL.createObjectURL(blob);setImage(blobUrl.current);setMessage(`${summary} Authenticated thumbnail retrieved.`);
      } catch {if(!signal.aborted)setMessage(`${summary} Thumbnail unavailable.`);}
    },'Video metadata request failed.');
  }
  return <main style={{maxWidth:760,margin:'40px auto',padding:20,display:'grid',gap:16}}>
    <h1>Directfin YouTube — connection test</h1>
    <p>Temporary Phase 5a diagnostic. The key is held in browser memory only; nothing is saved or synchronized. Playback and account libraries are not enabled here.</p>
    <form autoComplete="off" onSubmit={event=>{event.preventDefault();connect();}} style={{display:'grid',gap:12}}>
      <label>HTTPS API listener <input type="url" value={origin} onChange={e=>setOrigin(e.target.value)} disabled={connected||busy} required placeholder="https://directfin-api.example.net" /></label>
      <label>Personal API key <input type="password" value={key} onChange={e=>setKey(e.target.value)} disabled={connected||busy} autoComplete="off" spellCheck={false} required /></label>
      <div style={{display:'flex',gap:10}}><button disabled={connected||busy} type="submit">Test connection</button><button type="button" onClick={disconnect}>Disconnect / reset</button></div>
    </form>
    {connected && <form onSubmit={e=>{e.preventDefault();search();}} style={{display:'flex',gap:10}}><label>Search <input value={query} onChange={e=>setQuery(e.target.value)} /></label><button disabled={busy||!query.trim()}>Search</button></form>}
    <p role="status">{busy?'Request in progress… ':''}{message}</p>
    {image && <img src={image} alt="Authenticated Directfin thumbnail" width={240} style={{maxWidth:'100%',height:'auto'}} />}
    <ul style={{display:'grid',gap:10}}>{videos.map(video=><li key={video.id}><button disabled={busy} onClick={()=>inspect(video)}>Inspect</button>{' '}{video.title} — {video.author}</li>)}</ul>
  </main>;
}
