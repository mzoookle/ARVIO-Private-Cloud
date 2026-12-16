"use client";

import { useEffect, useMemo, useState } from 'react';
import { Play, LoaderCircle, Search } from 'lucide-react';
import { useTranslation } from '@/lib/i18n';
import { useSyncedYoutubeOrigin, useYoutubeLibrary, saveYoutubeCheckpoint } from '@/lib/youtube/sync';
import { useAppPick } from '@/lib/store';
import { YoutubeWebPlayer } from '@/components/youtube/YoutubeWebPlayer';
import { youtubeResumeStart } from '@/lib/youtube/playbackHistory';
import { InvidiousYoutubeProvider, type YoutubeVideo } from '@/lib/youtube/provider';
import { canUseGlobalYoutubeSearch, globalYoutubeDuration, globalYoutubeQuery } from '@/lib/youtube/globalSearch';
import { useDirectfinPreference } from '@/lib/youtube/directfinPreference';
import { DirectfinSearch } from '@/components/youtube/DirectfinSearch';
import './global-youtube-search.css';

interface Props {
  accountId?: string;
  query: string;
  onRemember: (query: string) => void;
  onConfigure: () => void;
}

/** Mount only in YT mode. A changed account/profile (parent key), instance or
 * query discards old results and cancels the outstanding request. */
export function GlobalYoutubeResults({ accountId, query, onRemember, onConfigure }: Props) {
  const {activeProfile,auth,profiles}=useAppPick("activeProfile","auth","profiles");
  const directfin=useDirectfinPreference(accountId,activeProfile,profiles);
  if(!activeProfile||!canUseGlobalYoutubeSearch(activeProfile)||auth?.userId!==accountId)return null;
  if(directfin.preference.backend==='directfin')return <section className="global-youtube-results" aria-label="YouTube"><DirectfinSearch key={JSON.stringify([accountId,activeProfile.id,directfin.revision])} client={directfin.client} query={query} onRemember={onRemember} onConfigure={onConfigure}/></section>;
  return <StandaloneYoutubeResults key={JSON.stringify([accountId,activeProfile.id])} accountId={accountId} query={query} onRemember={onRemember} onConfigure={onConfigure}/>;
}
function StandaloneYoutubeResults({ accountId, query, onRemember, onConfigure }: Props) {
  const t=useTranslation();
  const {activeProfile,auth}=useAppPick("activeProfile","auth");
  const config = useSyncedYoutubeOrigin(accountId,activeProfile?.id);
  const [playing,setPlaying]=useState<{video:YoutubeVideo;origin:string}|null>(null);
  const allowed=!!activeProfile&&canUseGlobalYoutubeSearch(activeProfile)&&auth?.userId===accountId;
  useEffect(()=>{setPlaying(null);},[config.origin,activeProfile?.id,accountId]);
  const provider = useMemo(() => config.origin ? new InvidiousYoutubeProvider(config.origin) : null, [config.origin]);
  const term = globalYoutubeQuery(query);
  return <section className="global-youtube-results" aria-label="YouTube">
    {!config.ready ? <p role="status">{t('Loading YouTube configuration…')}</p>
      : !provider ? <div className="global-youtube-empty">
          <p role={config.error ? 'alert' : undefined}>{config.error ? t('Could not read the synced instance. Retry when Cloud is available.') : t('Configure your Invidious instance.')}</p>
          <button type="button" className="secondary" onClick={onConfigure}>{t('Instance settings')}</button>
        </div>
      : !term ? <div className="global-youtube-empty"><Search size={32} aria-hidden /><p>{t('Search for a video to get started.')}</p></div>
      : <YoutubeQuery key={JSON.stringify([config.origin, term])} provider={provider} query={term} onRemember={onRemember} onPlay={video=>{if(allowed)setPlaying({video,origin:config.origin});}} />}
    {playing&&playing.origin===config.origin&&provider&&activeProfile&&allowed&&<GlobalPlayback key={JSON.stringify([config.origin,playing.video.id])} accountId={accountId} profileId={activeProfile.id} provider={provider} origin={config.origin} video={playing.video} onClose={()=>setPlaying(null)}/>}
  </section>;
}

function GlobalPlayback({accountId,profileId,provider,origin,video,onClose}:{accountId?:string;profileId:string;provider:InvidiousYoutubeProvider;origin:string;video:YoutubeVideo;onClose:()=>void}) {
  const {library,ready,error}=useYoutubeLibrary(accountId,profileId);
  if(!ready&&!error&&!video.live)return <div role="status">Loading playback history… <button className="secondary" onClick={onClose}>Cancel</button></div>;
  return <YoutubeWebPlayer provider={provider} origin={origin} video={video} accountId={accountId} profileId={profileId} kids={false}
    historyAvailable={ready&&!error} initialPositionMs={youtubeResumeStart(library.history.find(v=>v.id===video.id))}
    onCheckpoint={(sample,first)=>saveYoutubeCheckpoint(accountId,profileId,video,sample,first)} onClose={onClose}/>;
}

interface QueryProps {
  provider: InvidiousYoutubeProvider;
  query: string;
  onRemember: (query: string) => void;
  onPlay: (video: YoutubeVideo) => void;
}
function YoutubeQuery(props: QueryProps) {
  const [page, setPage] = useState(1);
  const [retry, setRetry] = useState(0);
  return <YoutubePage key={`${page}:${retry}`} {...props} page={page}
    onPage={setPage} onRetry={() => { props.provider.clearMetadataCache(); setRetry(n => n + 1); }} />;
}

function YoutubePage({ provider, query, onRemember, onPlay, page, onPage, onRetry }: QueryProps & {
  page: number;
  onPage: (page: number) => void;
  onRetry: () => void;
}) {
  const t = useTranslation();
  const [videos, setVideos] = useState<YoutubeVideo[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    const timer = setTimeout(() => {
      void provider.search(query, page, controller.signal)
        .then(result => { if (!controller.signal.aborted) setVideos(result); })
        .catch(() => { if (!controller.signal.aborted) setError(true); })
        .finally(() => { if (!controller.signal.aborted) setLoading(false); });
    }, 260);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [provider, query, page]);

  return <>
    <h2>{t('Search results')}</h2>
    {loading && <p className="global-youtube-status" role="status"><LoaderCircle size={20} className="spin" aria-hidden />{t('Loading')}</p>}
    {error && <div className="global-youtube-status" role="alert">
      <span>{t('Invidious request failed. Check HTTPS, CORS, the API routes and instance availability.')}</span>
      <button type="button" className="secondary" onClick={onRetry}>{t('Retry')}</button>
    </div>}
    {!loading && !error && videos.length === 0 && <p role="status">{t('No videos to display.')}</p>}
    {!loading && !error && <div className="global-youtube-grid">
      {videos.map(video => {
        const duration = globalYoutubeDuration(video.durationSeconds, video.live);
        return <a className="global-youtube-card" key={video.id} href={provider.watchUrl(video)}
          target="_blank" rel="noopener noreferrer" onClick={event => {onRemember(query);if(!event.ctrlKey&&!event.metaKey&&!event.shiftKey&&!event.altKey){event.preventDefault();onPlay(video);}}}>
          <div className="global-youtube-thumbnail">
            <img src={provider.thumbnail(video)} alt="" loading="lazy" decoding="async" referrerPolicy="no-referrer"
              onError={event => { event.currentTarget.style.visibility = 'hidden'; }} />
            {duration && <span>{duration}</span>}
          </div>
          <strong>{video.title}</strong>
          <small>{video.author}</small>
          <span className="global-youtube-watch"><Play size={13} aria-hidden />{t('Play in ARVIO')}</span>
        </a>;
      })}
    </div>}
    {!loading && (page > 1 || videos.length > 0) && <div className="search-pagination global-youtube-pagination">
      <button type="button" className="secondary" disabled={page === 1} onClick={() => onPage(page - 1)}>{t('Previous')}</button>
      <span aria-live="polite">{page}</span>
      <button type="button" className="secondary" disabled={error || !videos.length || page >= 100} onClick={() => onPage(page + 1)}>{t('Next')}</button>
    </div>}
  </>;
}
