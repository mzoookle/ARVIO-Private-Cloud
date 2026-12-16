const test=require('node:test'),assert=require('node:assert/strict'),{load}=require('./load.cjs');
const transport=load('lib/youtube/directfinTransport.ts');
const config=load('lib/youtube/directfinConfig.ts',{'./directfinTransport':transport});
const library=load('lib/youtube/library.ts',{'./provider':{}});
const value={backend:'directfin',connection:{origin:'https://example.invalid',key:'dfiv.'+'a'.repeat(32)+'.'+'b'.repeat(64),revision:'12445678-1234-1234-1234-123456789abc'}};
function device(root){
  const map=new Map(),localStorage={getItem:k=>map.get(k)??null,setItem:(k,v)=>map.set(k,v)};
  const window={localStorage,dispatchEvent:()=>{}};
  const player=load('lib/youtube/playbackDefaults.ts',{},{localStorage,window});
  const cloud=load('lib/youtube/settingsCloud.ts',{
    '../cloud':{pullRawPayload:async()=>structuredClone(root),mutateCloudPayload:async(_,edit)=>edit(root)},
    '../store/clients':{authClient:{session:{userId:'u'}}},'./library':library,'./directfinConfig':config,
    './playbackDefaults':player,'./directfinFeatures':load('lib/youtube/directfinFeatures.ts',{},{localStorage})
  },{localStorage,window,Event});
  return {cloud,localStorage,player,refresh:()=>cloud.refreshSettings('u','a','a',()=>true)};
}
test('existing adult device migrates once, other device restores, disconnect survives stale cache',async()=>{
  const root={profiles:[{id:'a'},{id:'b',isKidsProfile:true}],profileSettingsById:{a:{youtubeHistoryJson:'unchanged'}}};
  const a=device(root),b=device(root),key=config.directfinStorageKey('u','a');
  config.saveDirectfinPreference(a.localStorage,'u',{id:'a'},value);
  await a.refresh();await b.refresh();
  assert.equal(root.fieldUpdatedAt['p:a:youtubeConnectionJson'],1);
  assert.deepEqual(JSON.parse(b.localStorage.getItem(key)),value);
  await assert.rejects(b.cloud.saveConnection('u','b',value));
  await assert.rejects(b.cloud.saveConnection('other','a',value));
  await b.cloud.saveConnection('u','a',{backend:'invidious'});
  await a.refresh();
  assert.deepEqual(JSON.parse(a.localStorage.getItem(key)),{backend:'invidious'});
  assert.equal(root.profileSettingsById.a.youtubeHistoryJson,'unchanged');
  const scope={account:'u',profile:'a',adult:true};
  await a.cloud.savePlayer(scope,{quality:1080,startFullscreen:true});
  await b.refresh();
  assert.equal(b.player.readScopedYoutubePlaybackDefaults(scope).quality,1080);
  assert.equal(b.player.readScopedYoutubePlaybackDefaults(scope).startFullscreen,true);
});
