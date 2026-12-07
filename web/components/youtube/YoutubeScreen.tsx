"use client";
import { useEffect, useMemo, useState } from "react";
import { ExternalLink, Search, Settings } from "lucide-react";
import { useAppPick } from "@/lib/store";
import { useYoutubeOrigin, saveYoutubeOrigin } from "@/lib/youtube/config";
import { InvidiousYoutubeProvider, normalizeYoutubeOrigin, type YoutubeVideo } from "@/lib/youtube/provider";
import { useTranslation } from "@/lib/i18n";
import "./youtube.css";

export function YoutubeScreen() {
  const { activeProfile, setSection } = useAppPick("activeProfile", "setSection");
  const origin = useYoutubeOrigin();
  if (!activeProfile || activeProfile.isKidsProfile) return null;
  return <YoutubeView key={`${activeProfile.id}:${origin}`} origin={origin} leave={() => setSection("settings")} />;
}
function YoutubeView({ origin, leave }: { origin: string; leave: () => void }) {
  const t = useTranslation();
  const [setup, setSetup] = useState(!origin);
  const [url, setUrl] = useState(origin);
  const [configError, setConfigError] = useState("");
  const [input, setInput] = useState("");
  const [query, setQuery] = useState("");
  const [page, setPage] = useState(1);
  const [attempt, setAttempt] = useState(0);
  const [result, setResult] = useState<{ query: string; page: number; attempt: number; videos: YoutubeVideo[]; error: boolean } | null>(null);
  const provider = useMemo(() => origin ? new InvidiousYoutubeProvider(origin) : null, [origin]);
  const current = result?.query === query && result.page === page && result.attempt === attempt ? result : null;
  const loading = !setup && !!query && !current;
  useEffect(() => {
    if (!provider || !query || setup) return;
    const controller = new AbortController();
    provider.search(query, page, controller.signal).then(videos => {
      if (!controller.signal.aborted) setResult({ query, page, attempt, videos, error: false });
    }, () => {
      if (!controller.signal.aborted) setResult({ query, page, attempt, videos: [], error: true });
    });
    return () => controller.abort();
  }, [provider, query, page, attempt, setup]);
  function save(disable = false) {
    const next = disable ? "" : normalizeYoutubeOrigin(url);
    if (next === null || (!disable && !next)) { setConfigError(t("Enter an HTTP or HTTPS origin without a path, credentials, query or fragment.")); return; }
    if (next && typeof window !== "undefined" && window.location.protocol === "https:" && !next.startsWith("https://")) {
      setConfigError(t("An HTTPS ARVIO page requires an HTTPS Invidious instance.")); return;
    }
    try { saveYoutubeOrigin(next); setConfigError(""); setSetup(false); if (disable) leave(); }
    catch { setConfigError(t("Could not save the Invidious configuration.")); }
  }
  return <section className="screen yt-screen" aria-label="YouTube">
    <header className="yt-heading"><h1>YouTube</h1>{origin && !setup && <button className="yt-button" onClick={() => { setUrl(origin); setSetup(true); }}><Settings size={18} />{t("Instance settings")}</button>}</header>
    {setup ? <form className="yt-config" onSubmit={event => { event.preventDefault(); save(); }}>
      <p>{t("Configure your own Invidious instance to enable YouTube search on this browser. Videos open in a separate tab.")}</p>
      <label>{t("Invidious origin")}<input type="url" value={url} onChange={event => { setUrl(event.target.value); setConfigError(""); }} placeholder="https://invidious.example.net" required /></label>
      {configError && <p role="alert">{configError}</p>}
      <div className="yt-actions"><button className="yt-button" type="submit">{t("Save and enable")}</button>{origin && <><button className="yt-button" type="button" onClick={() => save(true)}>{t("Disable YouTube")}</button><button className="yt-button" type="button" onClick={() => { setSetup(false); setConfigError(""); }}>{t("Cancel")}</button></>}</div>
    </form> : <>
      <form className="yt-search" onSubmit={event => { event.preventDefault(); if (input.trim()) { setQuery(input.trim()); setPage(1); setAttempt(n => n + 1); } }}>
        <label><Search size={20} aria-hidden="true" /><input type="search" value={input} maxLength={200} onChange={event => setInput(event.target.value)} placeholder={t("Search YouTube videos")} aria-label={t("Search YouTube videos")} /></label>
        <button className="yt-button" type="submit" disabled={!input.trim()}>{t("Search")}</button>
      </form>
      <div aria-live="polite" className="yt-status">
        {!query ? t("Search for a video to get started.") : loading ? t("Searching…") : current?.error ? <><span role="alert">{t("Invidious search failed. Check the instance URL, network, HTTPS and CORS settings.")}</span> <button className="yt-button" onClick={() => setAttempt(n => n + 1)}>{t("Retry")}</button></> : current?.videos.length === 0 ? t("No videos found.") : null}
      </div>
      {provider && current && !current.error && <>
        <div className="yt-grid">{current.videos.map(video => <a className="yt-card" key={video.id} href={provider.watchUrl(video)} target="_blank" rel="noopener noreferrer" aria-label={`${video.title} — ${t("Open in Invidious")}`}>
          <div className="yt-thumbnail"><img src={provider.thumbnail(video)} alt="" loading="lazy" referrerPolicy="no-referrer" onError={e => { e.currentTarget.style.visibility = "hidden"; }} />{video.live ? <span>LIVE</span> : video.durationSeconds !== null && <span>{Math.floor(video.durationSeconds / 60)}:{String(video.durationSeconds % 60).padStart(2, "0")}</span>}</div>
          <strong>{video.title}</strong><div className="yt-author">{video.author}<ExternalLink size={14} aria-hidden="true" /></div>
        </a>)}</div>
        {(page > 1 || current.videos.length > 0) && <div className="yt-actions"><button className="yt-button" disabled={page <= 1} onClick={() => setPage(n => n - 1)}>{t("Previous")}</button><span>{t("Page")} {page}</span><button className="yt-button" disabled={page >= 100 || !current.videos.length} onClick={() => setPage(n => n + 1)}>{t("Next")}</button></div>}
      </>}
    </>}
  </section>;
}
