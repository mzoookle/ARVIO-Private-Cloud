import { feedVideos, type YoutubeChannel } from "./library";
import type { YoutubeVideo } from "./provider";

export async function loadSubscriptionFeed(channels: YoutubeChannel[], load: (id:string, signal:AbortSignal)=>Promise<{videos:YoutubeVideo[]}>, signal:AbortSignal, progress:(videos:YoutubeVideo[],failed:number)=>void) {
  let next=0, failed=0;
  const videos:YoutubeVideo[]=[];
  const queue=channels.slice(0,200);
  async function worker() {
    while (!signal.aborted && next<queue.length) {
      const channel=queue[next++];
      try { const result=await load(channel.id,signal); if (!signal.aborted) videos.push(...result.videos.slice(0,20)); }
      catch { if (!signal.aborted) failed++; }
      if (!signal.aborted) progress(feedVideos(videos),failed);
    }
  }
  await Promise.all(Array.from({length:Math.min(4,queue.length)},worker));
}
