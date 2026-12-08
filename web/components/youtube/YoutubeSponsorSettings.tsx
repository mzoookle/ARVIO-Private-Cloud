"use client";
import {useState} from 'react';
import {useSponsorPolicy,saveSponsorCategories} from '@/lib/youtube/sponsorSync';
import {sponsorCategories,sponsorLabels,type SponsorPolicy} from '@/lib/youtube/sponsor';
export function YoutubeSponsorSettings({accountId,profileId,onClose}:{accountId?:string;profileId:string;onClose:()=>void}){
  const state=useSponsorPolicy(accountId,profileId,false);
  const [draft,setDraft]=useState<SponsorPolicy|null>(null),[error,setError]=useState(''),[busy,setBusy]=useState(false);
  const value=draft??state.policy;
  return <form className="yt-config" onSubmit={e=>{e.preventDefault();setBusy(true);setError('');void saveSponsorCategories(accountId,profileId,false,value.categories).then(onClose,()=>setError('Could not save SponsorBlock categories.')).finally(()=>setBusy(false));}}>
    <h2>SponsorBlock categories</h2><p>Choose the segments to skip for this adult profile. Kids inherit the oldest adult’s selections. Change the server URL in ARVIO Settings.</p>
    {state.error&&<p role="alert">{state.error}</p>}{error&&<p role="alert">{error}</p>}
    {sponsorCategories.map(c=><label key={c} style={{display:'flex',alignItems:'center',gap:8}}><input style={{width:'auto'}} type="checkbox" disabled={!state.ready||busy} checked={value.categories.includes(c)} onChange={e=>setDraft({...value,categories:e.target.checked?[...value.categories,c]:value.categories.filter(x=>x!==c)})}/>{sponsorLabels[c]}</label>)}
    <div className="yt-actions"><button className="yt-button" disabled={!state.ready||!!state.error||busy}>Save</button><button className="yt-button" type="button" onClick={onClose} disabled={busy}>Cancel</button></div>
  </form>;
}
