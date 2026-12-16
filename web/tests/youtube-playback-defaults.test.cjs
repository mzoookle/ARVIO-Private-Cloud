const test=require('node:test');
const assert=require('node:assert/strict');
const {load}=require('./load.cjs');
const storage=()=>{const data=new Map();return {getItem:key=>data.get(key)??null,setItem:(key,value)=>data.set(key,String(value)),removeItem:key=>data.delete(key)};};
const plain=x=>JSON.parse(JSON.stringify(x));
test('playback defaults persist locally and retain the original fullscreen key',()=>{
  const localStorage=storage();const p=load('lib/youtube/playbackDefaults.ts',{},{window:{},localStorage});
  assert.deepEqual(plain(p.readYoutubePlaybackDefaults()),{startFullscreen:false,quality:null,showComments:true});
  localStorage.setItem('arvio.web.youtube.start-fullscreen.v1','true');
  assert.equal(p.readYoutubePlaybackDefaults().startFullscreen,true);
  p.saveYoutubePlaybackDefaults({startFullscreen:false,quality:1080,showComments:false});
  assert.deepEqual(plain(p.readYoutubePlaybackDefaults()),{startFullscreen:false,quality:1080,showComments:false});
  p.saveYoutubePlaybackDefaults({startFullscreen:true,quality:999,showComments:true});
  assert.equal(p.readYoutubePlaybackDefaults().quality,null);
});
test('preferred resolution falls back lower or Auto, never higher',()=>{
  const p=load('lib/youtube/playbackDefaults.ts');const qualities=[{id:'4k',height:2160,bitrate:40},{id:'hd',height:720,bitrate:5},{id:'hd2',height:720,bitrate:6}];
  assert.equal(p.preferredYoutubeQuality(1080,qualities).id,'hd2');
  assert.equal(p.preferredYoutubeQuality(2160,qualities).id,'4k');
  assert.equal(p.preferredYoutubeQuality(480,qualities),undefined);
  assert.equal(p.preferredYoutubeQuality(null,qualities),undefined);
});
test('guest default origin is used only when missing, explicit disable wins',()=>{
  const localStorage=storage();const window=new EventTarget();window.localStorage=localStorage;
  const provider=load('lib/youtube/provider.ts');
  const c=load('lib/youtube/config.ts',{'./provider':provider,react:{useSyncExternalStore:(_sub,read)=>read()}},{window,Event,process:{env:{NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL:'https://default.example.net'}}});
  assert.equal(c.useYoutubeOrigin(),'https://default.example.net');
  c.saveYoutubeOrigin('https://custom.example.net');assert.equal(c.useYoutubeOrigin(),'https://custom.example.net');
  c.saveYoutubeOrigin('');assert.equal(c.useYoutubeOrigin(),'');
});
test('SponsorBlock category and origin writes are independent, including explicit disable',async()=>{
  const localStorage=storage();const window=new EventTarget();
  const provider=load('lib/youtube/provider.ts');
  const sponsor=load('lib/youtube/sponsor.ts',{'./provider':provider});
  const root={profiles:[{id:'adult'},{id:'kid',isKidsProfile:true}],profileSettingsById:{adult:{unrelated:'keep'}}};
  const library={record:v=>v&&typeof v==='object'?v:{},stamp:(r,k)=>{r.fieldUpdatedAt={...r.fieldUpdatedAt,[k]:1};}};
  const sync=load('lib/youtube/sponsorSync.ts',{
    react:{},'../cloud':{mutateCloudPayload:async(_auth,edit)=>edit(root)},'../store/clients':{authClient:{session:{userId:'a'}}},'../store':{},'./library':library,'./sponsor':sponsor
  },{window,Event,localStorage,process:{env:{NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL:'https://default.example.net'}}});
  assert.equal(sync.defaultSponsorOrigin(),'https://default.example.net');
  await sync.saveSponsorCategories('a','adult',false,['sponsor','intro']);
  assert.equal(root.youtubeSponsorBlockUrl,undefined);
  const categories=root.profileSettingsById.adult.youtubeSponsorCategoriesJson;
  await sync.saveSponsorOrigin('a','adult',false,'https://custom.example.net');
  assert.equal(root.profileSettingsById.adult.youtubeProfileSponsorOrigin,'https://custom.example.net');
  await sync.saveSponsorOrigin('a','adult',false,'');
  assert.equal(root.profileSettingsById.adult.youtubeProfileSponsorOrigin,'');
  assert.equal(root.profileSettingsById.adult.youtubeSponsorCategoriesJson,categories);
  assert.equal(root.profileSettingsById.adult.unrelated,'keep');
  await assert.rejects(sync.saveSponsorOrigin('a','kid',false,'https://no.example.net'),/Adult profile required/);
  await assert.rejects(sync.saveSponsorCategories('a','kid',true,[]),/Adult profile required/);
  await sync.saveSponsorCategories(undefined,'adult',false,[]);
  assert.equal(localStorage.getItem('arvio.web.youtube.sponsor-origin.v1'),null);
  await sync.saveSponsorOrigin(undefined,'adult',false,'');
  assert.equal(localStorage.getItem('arvio.web.youtube.sponsor-origin.v1'),'');
});
