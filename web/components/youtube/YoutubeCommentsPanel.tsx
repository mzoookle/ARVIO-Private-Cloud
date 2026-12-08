"use client";
import {useEffect,useRef,useState} from 'react';
import {MessageSquare, X} from 'lucide-react';
import type {InvidiousYoutubeProvider,YoutubeVideo} from '@/lib/youtube/provider';
import {mergeYoutubeComments,parseYoutubeComments,type YoutubeComment} from '@/lib/youtube/comments';

export function YoutubeCommentsPanel({provider,video,hidden,onHide}:{provider:InvidiousYoutubeProvider;video:YoutubeVideo;hidden:boolean;onHide:()=>void}) {
  const [newest,setNewest]=useState(false);
  // Key the list by sort so previous results cannot flash under a new sort order.
  return <aside className="yt-comments-panel" aria-label="Comments" hidden={hidden}>
    <div className="yt-comments-heading"><h3><MessageSquare size={17} aria-hidden/> Comments</h3><button type="button" className="yt-player-icon" aria-label="Hide comments" onClick={onHide}><X size={20}/></button></div>
    <div className="yt-comments-sort" role="group" aria-label="Sort comments"><button className="yt-button" type="button" aria-pressed={!newest} onClick={()=>setNewest(false)}>Top</button><button className="yt-button" type="button" aria-pressed={newest} onClick={()=>setNewest(true)}>Newest</button></div>
    <CommentList key={String(newest)} provider={provider} video={video} newest={newest}/>
  </aside>;
}
function CommentList({provider,video,newest}:{provider:InvidiousYoutubeProvider;video:YoutubeVideo;newest:boolean}){
  const [comments,setComments]=useState<YoutubeComment[]>([]),[total,setTotal]=useState<number|undefined>();
  const [request,setRequest]=useState<{token?:string;attempt:number}>({attempt:0});
  const [next,setNext]=useState<string|undefined>();
  const [loading,setLoading]=useState(true),[error,setError]=useState(false);
  const seen=useRef(new Set<string>());
  useEffect(()=>{
    const c=new AbortController();setLoading(true);setError(false);
    void provider.comments(video,newest,request.token,c.signal).then(raw=>{
      const page=parseYoutubeComments(raw,video.id);if(c.signal.aborted)return;
      if(request.token)seen.current.add(request.token);
      setComments(old=>mergeYoutubeComments(old,page.comments));
      if(page.count!==undefined)setTotal(page.count);
      setNext(page.continuation&&!seen.current.has(page.continuation)?page.continuation:undefined);
    }).catch(()=>{if(!c.signal.aborted)setError(true);}).finally(()=>{if(!c.signal.aborted)setLoading(false);});
    return ()=>c.abort();
  },[provider,video,newest,request]);
  return <div className="yt-comments-list" tabIndex={0} aria-label="Comment list">
    {total!==undefined&&<p className="yt-comments-meta">{total.toLocaleString()} comments</p>}
    {comments.map(c=><article key={c.id} className="yt-comment">
      {c.pinned&&<span className="yt-comment-pinned">Pinned</span>}
      <div className="yt-comment-author"><strong>{c.author||'Unknown author'}</strong><span>{c.publishedText}</span></div>
      <p>{c.content}</p><div className="yt-comments-meta">{c.likes!==undefined&&<span>{c.likes.toLocaleString()} likes</span>}{c.replies!==undefined&&<span>{c.replies.toLocaleString()} replies</span>}</div>
    </article>)}
    {loading&&<p role="status">Loading comments…</p>}
    {error&&<div role="alert"><p>Comments unavailable. Try another sort order or retry.</p><button className="yt-button" type="button" onClick={()=>{setLoading(true);setRequest(old=>({...old,attempt:old.attempt+1}));}}>Retry</button></div>}
    {!loading&&!error&&!comments.length&&<p>No comments available.</p>}
    {!loading&&!error&&next&&comments.length<500&&<button className="yt-button" type="button" onClick={()=>{setLoading(true);setRequest(old=>({token:next,attempt:old.attempt+1}));}}>Load more comments</button>}
  </div>;
}
