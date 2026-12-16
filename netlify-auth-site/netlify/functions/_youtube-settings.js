"use strict";
const {randomUUID} = require("node:crypto");
const fields = ["youtubeConnectionJson", "youtubeProfileOrigin", "youtubeProfileSponsorOrigin",
  "youtubePlaybackJson", "youtubeWebPlayerJson", "youtubeSponsorCategoriesJson"];
function check(ok) {
  if (!ok) throw Object.assign(new Error("Invalid YouTube settings. Changing the Directfin server requires a new key."), {statusCode:400});
}
function origin(value) {
  check(typeof value === "string" && /^https:\/\/[^/?#@\\\s]+\/?$/i.test(value));
  let url;
  try { url = new URL(value); } catch { check(false); }
  return url.origin;
}
function parse(raw) {
  try { return JSON.parse(raw) || {}; } catch { return {}; }
}
function validConnection(raw) {
  try {
    const value = parse(raw), c = value.connection;
    if (value.backend === "invidious") return Object.keys(value).length === 1;
    return value.backend === "directfin" && !!c && origin(c.origin) === c.origin &&
      /^dfiv\.[a-f0-9]{32}\.[a-f0-9]{64}$/.test(c.key) &&
      /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/.test(c.revision);
  } catch { return false; }
}
function view(s,kids) {
  const c = parse(s.youtubeConnectionJson).connection;
  const playback = s.youtubePlaybackJson ? parse(s.youtubePlaybackJson) : null;
  if (kids) return {backend:"inherited",playback};
  return {
    backend:c?"directfin":"invidious", configured:!!c, origin:c?.origin || "",
    standalone:s.youtubeProfileOrigin ?? null, sponsorBlock:s.youtubeProfileSponsorOrigin ?? null,
    categories:parse(s.youtubeSponsorCategoriesJson).sponsorCategories ?? null, playback
  };
}
function changes(s,kids,value) {
  const current = view(s,kids), patch = {};
  const changed = k => Object.hasOwn(value,k) && JSON.stringify(value[k]) !== JSON.stringify(current[k]);
  if (kids) check(!value.key && !changed("backend") && !changed("origin") &&
    !changed("standalone") && !changed("sponsorBlock") && !changed("categories"));
  if (!kids && (changed("backend") || changed("origin") || value.key)) {
    check(["invidious","directfin"].includes(value.backend));
    if (value.backend === "directfin") {
      const data = {backend:"directfin", connection:{origin:origin(value.origin),key:value.key,revision:randomUUID()}};
      patch.youtubeConnectionJson = JSON.stringify(data);
      check(typeof value.key === "string" && validConnection(patch.youtubeConnectionJson));
    } else {
      check(!value.key);
      patch.youtubeConnectionJson = JSON.stringify({backend:"invidious"});
    }
  }
  for (const [name,field] of [["standalone","youtubeProfileOrigin"],["sponsorBlock","youtubeProfileSponsorOrigin"]]) {
    if (changed(name)) patch[field] = value[name] === "" ? "" : origin(value[name]);
  }
  if (changed("categories")) {
    const list=value.categories;
    check(Array.isArray(list) && list.every(x=>["sponsor","selfpromo","interaction","intro","outro","preview","filler","music_offtopic"].includes(x)));
    patch.youtubeSponsorCategoriesJson=JSON.stringify({sponsorCategories:[...new Set(list)]});
  }
  if (changed("playback")) {
    const p=value.playback;
    check(p && typeof p.startFullscreen==="boolean" && typeof p.showComments==="boolean" &&
      [null,144,240,360,480,720,1080,1440,2160].includes(p.quality));
    patch.youtubePlaybackJson=JSON.stringify({startFullscreen:p.startFullscreen,quality:p.quality,showComments:!kids && p.showComments});
  }
  return patch;
}
module.exports={fields,view,changes,validConnection};
