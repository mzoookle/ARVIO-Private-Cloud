"use client";
import { useEffect, useRef, useState } from "react";
import { mutateCloudPayload, pullRawPayload } from "../cloud";
import { authClient } from "../store/clients";
import { useYoutubeOrigin, saveYoutubeOrigin, defaultYoutubeOrigin } from "./config";
import { normalizeYoutubeOrigin, type YoutubeVideo } from "./provider";
import { applyYoutubeCheckpoint, requireYoutubeProfileNotDeleted, type YoutubeCheckpoint } from "./playbackHistory";
import { emptyLibrary, readLibrary, writeField, stamp, record, type LibraryField, type YoutubeLibrary } from "./library";

const change = "arvio:youtube-cloud-changed";
function checkAccount(accountId: string) {
  if (authClient.session?.userId !== accountId) throw new Error("Account changed. Sign in again.");
}
function announce() { window.dispatchEvent(new Event(change)); }
/** Fresh, serialized account mutation; checkpoint writes never depend on a mounted React hook. */
export async function saveYoutubeCheckpoint(accountId: string | undefined, profileId: string, video: YoutubeVideo,
    checkpoint: YoutubeCheckpoint, first: boolean): Promise<boolean> {
  try {
    if (accountId) {
      checkAccount(accountId);
      await mutateCloudPayload(authClient, root => {
        checkAccount(accountId);
        requireYoutubeProfileNotDeleted(root, profileId);
        const before = readLibrary(root, profileId);
        const after = applyYoutubeCheckpoint(before, video, checkpoint, first);
        if (after !== before) writeField(root, profileId, "history", after);
      });
      checkAccount(accountId);
    } else {
      const key = libraryStorageKey(profileId);
      const raw = window.localStorage.getItem(key);
      const root = raw ? record(JSON.parse(raw)) : {};
      const before = readLibrary(root, profileId);
      const after = applyYoutubeCheckpoint(before, video, checkpoint, first);
      if (after !== before) {
        writeField(root, profileId, "history", after);
        window.localStorage.setItem(key, JSON.stringify(root));
      }
    }
    announce();
    return true;
  } catch { return false; }
}
/** Read the same profile history used by standalone Invidious and Android. */
export async function readYoutubePlaybackLibrary(accountId:string|undefined,profileId:string):Promise<YoutubeLibrary> {
  if(accountId) {
    checkAccount(accountId);
    const root=await pullRawPayload(authClient);
    checkAccount(accountId);
    requireYoutubeProfileNotDeleted(root,profileId);
    return readLibrary(root,profileId);
  }
  const raw=window.localStorage.getItem(libraryStorageKey(profileId));
  return readLibrary(raw?record(JSON.parse(raw)):{},profileId);
}
export function useSyncedYoutubeOrigin(accountId: string | undefined, owner?:string) {
  const local = useYoutubeOrigin();
  const [cloud,setCloud] = useState<{account:string;owner?:string;origin:string;error?:string}|null>(null);
  useEffect(()=>{
    if (!accountId) return;
    let cancelled=false, running=false, queued=false;
    async function refresh() {
      if (cancelled) return;
      if (running) { queued=true; return; }
      running=true;
      try {
        checkAccount(accountId!);
        const root=await pullRawPayload(authClient);
        checkAccount(accountId!);
        const raw=(owner?record(record(root.profileSettingsById)[owner]).youtubeProfileOrigin:undefined)??root.youtubeInstanceUrl;
        const origin=raw === "" ? "" : normalizeYoutubeOrigin(raw);
        if (raw != null && origin === null) throw new Error("Invalid synced Invidious origin");
        if (!cancelled) setCloud({account:accountId!,owner,origin:raw==null?defaultYoutubeOrigin():origin??""});
      } catch { if (!cancelled) setCloud(previous=>({account:accountId!,owner,origin: previous && previous.account === accountId && previous.owner===owner ? previous.origin : "",error:"Could not read the synced instance. Retry when Cloud is available."})); }
      finally { running=false; if(queued && !cancelled){queued=false;void refresh();} }
    }
    void refresh(); const timer=window.setInterval(refresh,15000);
    window.addEventListener(change,refresh); window.addEventListener("focus",refresh);
    return ()=>{cancelled=true;window.clearInterval(timer);window.removeEventListener(change,refresh);window.removeEventListener("focus",refresh);};
  },[accountId,owner]);
  return accountId ? {origin:cloud?.account===accountId&&cloud.owner===owner?cloud.origin:"",ready:cloud?.account===accountId&&cloud.owner===owner,error:cloud?.account===accountId&&cloud.owner===owner?cloud.error:undefined} : {origin:local,ready:true,error:undefined};
}
export async function saveSyncedYoutubeOrigin(accountId:string|undefined,value:string,owner?:string) {
  const origin=value === "" ? "" : normalizeYoutubeOrigin(value);
  if (origin===null) throw new Error("Invalid Invidious origin");
  if (!accountId) { saveYoutubeOrigin(origin); return; }
  checkAccount(accountId);
  await mutateCloudPayload(authClient,root=>{
    checkAccount(accountId);
    if(owner){
      requireYoutubeProfileNotDeleted(root,owner);
      if(!Array.isArray(root.profiles)||!root.profiles.some(p=>p.id===owner&&!p.isKidsProfile))throw Error('Adult profile required');
      const map=record(root.profileSettingsById);
      root.profileSettingsById={...map,[owner]:{...record(map[owner]),youtubeProfileOrigin:origin}};
      stamp(root,'p:'+owner+':youtubeProfileOrigin');
      return;
    }
    root.youtubeInstanceUrl=origin; stamp(root,"g:youtubeInstanceUrl");
  });
  announce();
}

// Local-only library is scoped to the guest profile. Signed-in users operate on a fresh cloud
// snapshot, never on another account's local data. Failed writes are surfaced instead of silently
// claiming success. This intentionally requires Cloud connectivity for signed-in library edits.
function libraryStorageKey(profileId:string){
  return `arvio.web.youtube.library:${encodeURIComponent(profileId)}`;
}
export function useYoutubeLibrary(accountId:string|undefined,profileId:string) {
  const cloudAccount=accountId;
  const key=libraryStorageKey(profileId);
  const [library,setLibrary]=useState<YoutubeLibrary>(emptyLibrary);
  const [ready,setReady]=useState(false);
  const [error,setError]=useState("");
  const [busy,setBusy]=useState(false);
  const pending=useRef(0), generation=useRef(0), revision=useRef(0);
  function adopt(next:YoutubeLibrary) {setLibrary(next);}
  function localRoot():Record<string,unknown> {
    const raw=window.localStorage.getItem(key);
    return raw ? record(JSON.parse(raw)) : {};
  }
  useEffect(()=>{
    const id=++generation.current;
    let reading=false;
    async function refresh() {
      if (reading || pending.current || generation.current!==id) return;
      reading=true;
      const version=revision.current;
      try {
        if(cloudAccount) checkAccount(cloudAccount);
        const root=cloudAccount ? await pullRawPayload(authClient) : localRoot();
        if(cloudAccount) checkAccount(cloudAccount);
        if(generation.current===id && revision.current===version && !pending.current) {adopt(readLibrary(root,profileId));setReady(true);setError("");}
      } catch {if(generation.current===id) setError("Could not load YouTube library. Retry when Cloud is available.");}
      finally {reading=false;}
    }
    void refresh(); const timer=window.setInterval(refresh,15000);
    window.addEventListener(change,refresh);window.addEventListener("focus",refresh);
    return ()=>{generation.current++;window.clearInterval(timer);window.removeEventListener(change,refresh);window.removeEventListener("focus",refresh);};
  },[cloudAccount,profileId,key]);
  async function edit(field:LibraryField, transform:(lib:YoutubeLibrary)=>YoutubeLibrary) {
    const id=generation.current;
    revision.current++;pending.current++;setBusy(true);
    try {
      if(cloudAccount) {
        checkAccount(cloudAccount);
        await mutateCloudPayload(authClient,root=>{
          checkAccount(cloudAccount);
          requireYoutubeProfileNotDeleted(root, profileId);
          const before=readLibrary(root,profileId);
          writeField(root,profileId,field,transform(before));
        });
        checkAccount(cloudAccount);
        const root=await pullRawPayload(authClient);
        checkAccount(cloudAccount);
        if(generation.current===id) adopt(readLibrary(root,profileId));
        announce();
      } else {
        const root=localRoot();
        const next=transform(readLibrary(root,profileId));
        writeField(root,profileId,field,next);
        window.localStorage.setItem(key,JSON.stringify(root));
        if(generation.current===id) adopt(next);
        announce();
      }
      if(generation.current===id) {setReady(true);setError("");}
    } catch {if(generation.current===id) setError("YouTube library change could not be saved. Please retry.");}
    finally {pending.current--;if(generation.current===id && !pending.current)setBusy(false);}
  }
  return {library,ready,error,busy,edit};
}
