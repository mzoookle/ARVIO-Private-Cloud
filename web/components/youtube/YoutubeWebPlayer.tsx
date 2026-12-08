"use client";
import { useEffect, useRef, useState } from "react";
import { ExternalLink, RotateCw, X } from "lucide-react";
import { isProxiedDashRequest, type InvidiousYoutubeProvider, type YoutubeVideo } from "@/lib/youtube/provider";
import "./youtube-web-player.css";

type Props = { provider: InvidiousYoutubeProvider; origin: string; video: YoutubeVideo; onClose: () => void };

/** Phase 8a: a reusable native browser player; no library writes or external stream persistence. */
export function YoutubeWebPlayer({provider, origin, video, onClose}: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [attempt, setAttempt] = useState(0);
  const [failure, setFailure] = useState("");
  useEffect(() => {
    const node = dialog.current;
    if (!node) return;
    const previous = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    if (!node.open) node.showModal();
    return () => {
      if (node.open) node.close();
      if (previous?.isConnected) previous.focus({preventScroll: true});
    };
  }, []);
  return <dialog ref={dialog} className="yt-web-player" aria-label={video.title}
    onCancel={event=>{event.preventDefault();onClose();}} onKeyDown={event=>{
      if(event.key==="Escape"&&!document.fullscreenElement){event.preventDefault();event.stopPropagation();onClose();}
    }}>
    <header className="yt-heading"><h2>{video.title}</h2><button type="button" className="yt-button" autoFocus onClick={onClose}><X size={18}/>Close</button></header>
    {failure ? <div role="alert" className="yt-web-failure"><p>{failure}</p>
      <button type="button" className="yt-button" onClick={()=>{setFailure("");setAttempt(n=>n+1);}}><RotateCw size={16}/>Retry playback</button></div>
      : <DashSurface key={attempt} provider={provider} origin={origin} video={video} onFailure={setFailure}/>}
    <div className="yt-actions"><a className="yt-button" href={provider.watchUrl(video)} target="_blank" rel="noopener noreferrer"><ExternalLink size={16}/>Open in Invidious</a></div>
    <p className="yt-status">Proxied DASH • Automatic quality • Web playback history and SponsorBlock are not connected yet.</p>
  </dialog>;
}

function DashSurface({provider, origin, video, onFailure}: Omit<Props,"onClose"> & {onFailure: (message: string)=>void}) {
  const element = useRef<HTMLVideoElement>(null);
  const [ready, setReady] = useState(false);
  const [resolution, setResolution] = useState("");
  useEffect(() => {
    const media = element.current;
    if (!media) return;
    const abort = new AbortController();
    let dispose: (()=>void) | undefined;
    let failed = false;
    const fail = (message: string) => {
      if (abort.signal.aborted || failed) return;
      failed = true;
      onFailure(message);
    };
    const timer = window.setTimeout(()=>fail("DASH playback timed out. Check the Invidious manifest and media proxy routes."), 45000);
    const size = () => { if(media.videoWidth && media.videoHeight) setResolution(`${media.videoWidth} × ${media.videoHeight}`); };
    const canPlay = () => { window.clearTimeout(timer); setReady(true); size(); };
    const mediaError = () => fail("The browser could not decode or load the DASH media. Try Invidious directly.");
    media.addEventListener("canplay",canPlay);
    media.addEventListener("resize",size);
    media.addEventListener("error",mediaError);
    void (async()=>{
      try {
        if(video.live) throw new Error("Live streams require the external player in Phase 8a");
        if(typeof MediaSource === "undefined" && !("ManagedMediaSource" in window)) throw new Error("This browser has no Media Source Extensions support");
        const manifest = await provider.dashManifest(video,abort.signal);
        if(abort.signal.aborted || failed) return;
        const dash = await import("dashjs");
        if(abort.signal.aborted || failed) return;
        const engine = dash.MediaPlayer().create();
        dispose = () => engine.destroy();
        // Initialize without a source, then install the guard before the first network request.
        engine.initialize(media,undefined,false);
        engine.addRequestInterceptor(async request => {
          if(!isProxiedDashRequest(origin,request.url)) {
            fail("DASH requested an unapproved media origin. Use the configured Invidious proxy or open Invidious directly.");
            throw new Error("Unapproved DASH request origin");
          }
          return request;
        });
        engine.on("error",()=>fail("DASH playback failed. Check the manifest, media proxy, CORS and browser codec support."));
        engine.attachSource(manifest);
        // Autoplay can be rejected by browser policy. Native controls remain available.
        engine.on("streamInitialized",()=>{ if(!abort.signal.aborted&&!failed) void media.play().catch(()=>{}); });
      } catch {
        fail("Could not start proxied DASH playback. Check the Invidious API, manifest, CORS and browser support.");
      }
    })();
    return () => {
      abort.abort();
      window.clearTimeout(timer);
      media.removeEventListener("canplay",canPlay);
      media.removeEventListener("resize",size);
      media.removeEventListener("error",mediaError);
      media.pause();
      try { dispose?.(); } finally { media.removeAttribute("src"); media.load(); }
    };
  }, [provider,origin,video,onFailure]);
  return <div className="yt-web-surface">
    <video ref={element} controls playsInline preload="metadata" aria-label={video.title}/>
    <div className="yt-web-status" aria-live="polite">{ready ? `DASH · Auto${resolution ? ` · ${resolution}` : ""}` : "Loading proxied DASH…"}</div>
  </div>;
}
