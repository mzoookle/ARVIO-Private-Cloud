const test=require('node:test');const assert=require('node:assert/strict');
const {load}=require('./load.cjs');
const {parseYoutubeComments,mergeYoutubeComments}=load('lib/youtube/comments.ts');
const {InvidiousYoutubeProvider}=load('lib/youtube/provider.ts',{}, {fetch});
const video={id:'abcdefghijk',live:false};
test('only bounded plain text is retained; no HTML or author links',()=>{
  const page=parseYoutubeComments({videoId:video.id,commentCount:2,comments:[{commentId:'a',author:'A',content:'Hello',contentHtml:'<script>',authorThumbnail:'https://tracker.example/a',likeCount:3,replies:{replyCount:2},isPinned:true},{commentId:'a',content:'duplicate'},{commentId:'b',contentHtml:'HTML only'}],continuation:'next+/='},video.id);
  assert.equal(page.comments.length,1);assert.equal(page.comments[0].content,'Hello');assert.equal(page.comments[0].likes,3);assert.equal(page.comments[0].replies,2);assert.equal(page.comments[0].pinned,true);assert.equal(page.continuation,'next+/=');assert.equal(page.count,2);assert.ok(!JSON.stringify(page).includes('tracker'));
});
test('rejects malformed and wrong-video responses',()=>{
  for(const raw of [null,{},[],{error:'unavailable',comments:[]},{videoId:'wrong',comments:[]}])assert.throws(()=>parseYoutubeComments(raw,video.id));
});
test('invalid numeric fields, token and empty comments are safe',()=>{
  const p=parseYoutubeComments({comments:[{commentId:'a',content:'Text',likeCount:-1,replies:{replyCount:'3'}}],continuation:' '.repeat(20)},video.id);
  assert.equal(p.comments[0].likes,undefined);assert.equal(p.comments[0].replies,undefined);assert.equal(p.continuation,undefined);
});
test('pagination deduplicates and caps the collection',()=>{
  const previous=Array.from({length:499},(_,i)=>({id:String(i)}));const merged=mergeYoutubeComments(previous,[{id:'0'},{id:'new'},{id:'extra'}]);assert.equal(merged.length,500);assert.equal(merged[499].id,'new');
});
test('provider uses configured instance and safely encodes query parameters',async()=>{
  const client=new InvidiousYoutubeProvider('https://iv.example.net',async(url,init)=>{
    assert.equal(url.origin,'https://iv.example.net');assert.equal(url.pathname,'/api/v1/comments/abcdefghijk');assert.equal(url.searchParams.get('sort_by'),'new');assert.equal(url.searchParams.get('source'),'youtube');assert.equal(url.searchParams.get('format'),'json');assert.equal(url.searchParams.get('continuation'),'next+/=&');assert.equal(init.credentials,'omit');assert.equal(init.redirect,'error');return Response.json({comments:[]});
  });await client.comments(video,true,'next+/=&');await assert.rejects(client.comments({...video,id:'../admin'}));await assert.rejects(client.comments(video,false,'x'.repeat(8193)));
});
