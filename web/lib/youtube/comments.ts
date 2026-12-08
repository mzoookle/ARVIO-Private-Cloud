export type YoutubeComment = {id:string;author:string;content:string;publishedText:string;likes?:number;replies?:number;pinned:boolean};
export type YoutubeCommentPage = {comments:YoutubeComment[];continuation?:string;count?:number};
const object = (v:unknown):Record<string,unknown> => v && typeof v === 'object' && !Array.isArray(v) ? v as Record<string,unknown> : {};
const text = (v:unknown,max:number) => typeof v === 'string' ? v.slice(0,max) : '';
const count = (v:unknown) => typeof v === 'number' && Number.isSafeInteger(v) && v>=0 && v<=2147483647 ? v : undefined;
/** Ignore HTML and remote images; comments are displayed as plain text. */
export function parseYoutubeComments(raw:unknown,videoId:string):YoutubeCommentPage {
  const root=object(raw);
  if ('error' in root || (typeof root.videoId==='string'&&root.videoId!==videoId) || !Array.isArray(root.comments)) throw new Error('Comments unavailable');
  const comments:YoutubeComment[]=[];const seen=new Set<string>();
  for(const value of root.comments){
    const c=object(value),id=c.commentId,content=text(c.content,8000);
    if(typeof id!=='string'||!id.trim()||id.length>512||seen.has(id)||!content.trim())continue;
    seen.add(id);comments.push({id,content,author:text(c.author,200),publishedText:text(c.publishedText,120),likes:count(c.likeCount),replies:count(object(c.replies).replyCount),pinned:c.isPinned===true});
    if(comments.length>=100)break;
  }
  const continuation=typeof root.continuation==='string'&&root.continuation.trim()&&root.continuation.length<=8192?root.continuation:undefined;
  return {comments,continuation,count:count(root.commentCount)};
}
export function mergeYoutubeComments(previous:YoutubeComment[],page:YoutubeComment[]):YoutubeComment[]{
  const result=new Map(previous.map(c=>[c.id,c]));for(const c of page)if(!result.has(c.id))result.set(c.id,c);return [...result.values()].slice(0,500);
}
