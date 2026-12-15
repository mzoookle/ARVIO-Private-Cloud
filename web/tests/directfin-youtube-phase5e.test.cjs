const test=require('node:test');const assert=require('node:assert/strict');const fs=require('node:fs');const path=require('node:path');const {load}=require('./load.cjs');
const plain=v=>JSON.parse(JSON.stringify(v));
function storage(){const entries=new Map();return {getItem:k=>entries.get(k)??null,setItem:(k,v)=>entries.set(k,v),entries};}
test('kids quality, codec and captions persist without modifying adult defaults or auto-skip',()=>{
 const localStorage=storage();const f=load('lib/youtube/directfinFeatures.ts',{}, {localStorage});
 const adult={height:1080,codec:'VP9',caption:'en',autoSkip:false};f.saveDirectfinPlayerDefaults('a','adult',false,adult);
 assert.deepEqual(plain(f.readKidsDirectfinPlayerDefaults('a','child','adult')),adult);
 f.saveKidsDirectfinPlayerDefaults('a','child',{height:720,codec:'H.264',caption:'fr',autoSkip:true});
 assert.deepEqual(plain(f.readKidsDirectfinPlayerDefaults('a','child','adult')),{height:720,codec:'H.264',caption:'fr',autoSkip:false});
 assert.deepEqual(plain(f.readDirectfinPlayerDefaults('a','adult')),adult);
 assert.deepEqual(plain(f.readKidsDirectfinPlayerDefaults('a','other','adult')),adult);
 assert.equal(f.readKidsDirectfinPlayerDefaults('other','child','adult').height,null);
});
test('standalone kids playback preferences cannot overwrite shared defaults or enable comments',()=>{
 const localStorage=storage();const f=load('lib/youtube/playbackDefaults.ts',{}, {window:{},localStorage});
 const adult={startFullscreen:false,quality:1080,showComments:true};f.saveYoutubePlaybackDefaults(adult);
 const scope={account:'a',profile:'child'};f.saveScopedYoutubePlaybackDefaults({startFullscreen:true,quality:720,showComments:true},false,scope);
 assert.deepEqual(plain(f.readScopedYoutubePlaybackDefaults(scope)),{startFullscreen:true,quality:720,showComments:false});
 assert.deepEqual(plain(f.readYoutubePlaybackDefaults()),adult);
 assert.equal(f.readScopedYoutubePlaybackDefaults({account:'b',profile:'child'}).quality,1080);
});
test('child UI uses only metadata and ARVIO profile library operations; settings use shared Settings controls',()=>{
 const read=p=>fs.readFileSync(path.join(__dirname,'..',p),'utf8');
 const search=read('components/youtube/DirectfinSearch.tsx'),actions=read('components/youtube/DirectfinAccountActions.tsx'),player=read('components/youtube/DirectfinPlayer.tsx');
 const child=search.slice(search.indexOf('function KidsLibrary'))+actions.slice(actions.indexOf('function KidsActions'))+read('components/youtube/useDirectfinKidsProgress.ts');
 assert.doesNotMatch(child,/client\.account\w+\(|mutateCloudPayload|pullRawPayload/);assert.match(player,/useDirectfinProgress\(client,video.id,!!activeProfile&&!kids/);assert.match(player,/useDirectfinKidsProgress\(accountId,profileId,video,kids/);
 const settings=read('components/settings/sections/YoutubeInstances.tsx');for(const token of ['<Segmented','<ScopeBadge','st-form','st-input','st-status'])assert.ok(settings.includes(token));assert.doesNotMatch(settings,/className="yt-|subsequent updates/);
 const standalone=read('components/youtube/YoutubeScreen.tsx');assert.match(standalone,/useYoutubeLibrary\(accountId,profileId\)/);assert.match(standalone,/saveYoutubeCheckpoint\(accountId,profileId,playing,sample,first\)/);
});
