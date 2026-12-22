"use client";
import { browserSelfhostRuntimeConfig } from "../selfhostRuntimeConfig";
import {useEffect,useState} from 'react';
import {mutateCloudPayload,pullRawPayload} from '../cloud';
import {authClient} from '../store/clients';
import {useAppPick} from '../store';
import {record,stamp} from './library';
import {canonicalSponsorCategories,defaultSponsorPolicy,readSponsorCategories,sponsorOrigin,sponsorOwner,type SponsorPolicy,type SponsorProfile} from './sponsor';
const field='youtubeSponsorCategoriesJson',originField='youtubeSponsorBlockUrl',change='arvio:youtube-sponsor-changed';
const guestOrigin='arvio.web.youtube.sponsor-origin.v1',guestCategories=(id:string)=>`arvio.web.youtube.sponsor-categories:${encodeURIComponent(id)}`;
export function defaultSponsorOrigin(): string {
  const runtime = browserSelfhostRuntimeConfig();
  return sponsorOrigin(runtime ? runtime.sponsorBlockOrigin : process.env.NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL ?? "") ?? "";
}
const list=(raw:unknown):unknown[]=>{const parsed=typeof raw==='string'?JSON.parse(raw):raw;return Array.isArray(parsed)?parsed:[];};
function accountCheck(id:string){if(authClient.session?.userId!==id)throw Error('Account changed');}
function owner(profileId:string,kids:boolean,profiles:SponsorProfile[]){return kids?sponsorOwner(profiles):profileId;}
async function readPolicy(accountId:string|undefined,profileId:string,kids:boolean,profiles:SponsorProfile[]):Promise<SponsorPolicy>{
  if(accountId){
    accountCheck(accountId);const root=await pullRawPayload(authClient);accountCheck(accountId);
    const deleted=new Set(list(root.deletedProfileIds));
    const synced=list(root.profiles).map(record).filter(p=>typeof p.id==='string'&&!deleted.has(p.id)).map(p=>({id:p.id as string,isKidsProfile:p.isKidsProfile===true,createdAt:typeof p.createdAt==='number'?p.createdAt:0}));
    const id=owner(profileId,kids,synced);
    const origin=sponsorOrigin((id?record(record(root.profileSettingsById)[id]).youtubeProfileSponsorOrigin:undefined)??root[originField]??defaultSponsorOrigin());if(origin===null)throw Error('Invalid SponsorBlock origin');
    return {origin,categories:id?readSponsorCategories(record(record(root.profileSettingsById)[id])[field]):['sponsor']};
  }
  const id=owner(profileId,kids,profiles);
  return {origin:sponsorOrigin(localStorage.getItem(guestOrigin)??defaultSponsorOrigin())??'',categories:id?readSponsorCategories(localStorage.getItem(guestCategories(id))):['sponsor']};
}
export function useSponsorPolicy(accountId:string|undefined,profileId:string,kids:boolean){
  const {profiles}=useAppPick('profiles');
  const ownerId=owner(profileId,kids,profiles);
  const [state,setState]=useState<{policy:SponsorPolicy;ready:boolean;error:string}>({policy:defaultSponsorPolicy(),ready:false,error:''});
  useEffect(()=>{
    let active=true,generation=0;
    const refresh=()=>{const id=++generation;void readPolicy(accountId,profileId,kids,profiles).then(policy=>{if(active&&id===generation)setState({policy,ready:true,error:''});},()=>{if(active&&id===generation)setState({policy:defaultSponsorPolicy(),ready:true,error:'Could not load SponsorBlock settings.'});});};
    setState({policy:defaultSponsorPolicy(),ready:false,error:''});refresh();window.addEventListener(change,refresh);window.addEventListener('focus',refresh);
    return()=>{active=false;window.removeEventListener(change,refresh);window.removeEventListener('focus',refresh);};
  // Guest owner changes require a new read; Cloud uses the canonical profiles in its snapshot.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  },[accountId,profileId,kids,ownerId]);
  return state;
}
/** Independent mutations keep category saves from materializing or overwriting a URL. */
async function writeSponsorSettings(accountId:string|undefined,profileId:string,kids:boolean,patch:Partial<SponsorPolicy>){
  if(kids)throw Error('Adult profile required');
  const origin=patch.origin===undefined?undefined:sponsorOrigin(patch.origin);
  if(origin===null)throw Error('Use an HTTPS origin without a path or credentials');
  const json=patch.categories===undefined?undefined:JSON.stringify({subscriptions:[],history:[],watchLater:[],playlists:[],sponsorCategories:canonicalSponsorCategories(patch.categories)});
  if(accountId){accountCheck(accountId);await mutateCloudPayload(authClient,root=>{
    accountCheck(accountId);
    const profile=list(root.profiles).map(record).find(p=>p.id===profileId);
    if(!profile||profile.isKidsProfile===true||list(root.deletedProfileIds).includes(profileId))throw Error('Adult profile required');
    const byProfile=record(root.profileSettingsById),prior=record(byProfile[profileId]);
    if(origin!==undefined&&prior.youtubeProfileSponsorOrigin!==origin){
      prior.youtubeProfileSponsorOrigin=origin;
      root.profileSettingsById={...byProfile,[profileId]:prior};
      stamp(root,'p:'+profileId+':youtubeProfileSponsorOrigin');
    }
    if(json!==undefined&&prior[field]!==json){root.profileSettingsById={...byProfile,[profileId]:{...prior,[field]:json}};stamp(root,`p:${profileId}:${field}`);}
  });accountCheck(accountId);}else{
    if(origin!==undefined)localStorage.setItem(guestOrigin,origin);
    if(json!==undefined)localStorage.setItem(guestCategories(profileId),json);
  }
  window.dispatchEvent(new Event(change));
}
export function saveSponsorOrigin(accountId:string|undefined,profileId:string,kids:boolean,origin:string){return writeSponsorSettings(accountId,profileId,kids,{origin});}
export function saveSponsorCategories(accountId:string|undefined,profileId:string,kids:boolean,categories:SponsorPolicy['categories']){return writeSponsorSettings(accountId,profileId,kids,{categories});}
export function saveSponsorPolicy(accountId:string|undefined,profileId:string,kids:boolean,policy:SponsorPolicy){return writeSponsorSettings(accountId,profileId,kids,policy);}
