/*! Modified by the ARVIO Private Cloud contributors from upstream ARVIO. */
// App store (lib/store.tsx): openDetails and the source search: addon streams plus Xtream VOD, home-server and
// Telegram sources.
import { useCallback, useRef } from "react";
import { getStreamsProgressive } from "../addons";
import { isAddonNative } from "../addonNative";
import { isYouTubeItem } from "../youtubeCollection";
import { config } from "../config";
import { resolveTmdbId } from "../tmdb";
import { loadDetails } from "@/components/details/detailsLoaders";
import { resumeFromContinueWatching } from "../playerResume";
import { isAllowedForProfile } from "../kidsGate";
import { kidsLevelOf } from "../kids";
import type { MediaItem, StreamSource } from "../types";
import { getPriorityConfig } from "./settings";
import type { StoreCore } from "./core";

export function useDetailsSources(store: StoreCore) {
  const { activeProfileRef, addonsRef, continueWatching, playbackGeneration, setBusy, setSelected, setSelectedEpisode, setStreams, setToast, settingsRef, sourceGeneration } = store;
  // Merge a fresh addon-stream list in without dropping IPTV VOD sources that
  // were appended asynchronously (they carry addonId "iptv_xtream_vod").
  const mergeStreams = useCallback((incoming: StreamSource[]) => {
    setStreams((prev) => {
      // Preserve the supplemental sources injected in parallel (Xtream VOD and
      // home-server files) when the addon/debrid streams resolve.
      const extras = prev.filter(
        (source) =>
          source.addonId === "iptv_xtream_vod" ||
          source.addonId === "home_server" ||
          source.addonId === "telegram_native"
      );
      const seen = new Set(incoming.map((s) => s.url ?? s.source));
      return [...incoming, ...extras.filter((s) => !seen.has(s.url ?? s.source))];
    });
  }, []);

  // Look up the opened title in the Xtream VOD/series catalog and append any
  // match as a supplemental source (parity with the Android app).
  const appendVodSources = useCallback((item: MediaItem, season?: number, episode?: number, writeToStore = true) => {
    const generation = sourceGeneration.current;
    const playlists = settingsRef.current.iptvPlaylists;
    if (!playlists?.length) return Promise.resolve([] as StreamSource[]);
    return (async () => {
      try {
        const { findMovieVodSources, findEpisodeVodSource } = await import("../xtreamVod");
        const ua = settingsRef.current.customUserAgent;
        const sources = season != null && episode != null
          ? await findEpisodeVodSource(playlists, item, season, episode, ua)
          : await findMovieVodSources(playlists, item, ua);
        if (!sources.length || (writeToStore && sourceGeneration.current !== generation)) return [];
        if (writeToStore) setStreams((prev) => {
          const seen = new Set(prev.map((s) => s.url ?? s.source));
          const fresh = sources.filter((s) => s.url && !seen.has(s.url));
          return fresh.length ? [...prev, ...fresh] : prev;
        });
        return sources;
      } catch {
        // VOD is best-effort; addon sources are unaffected on failure.
        return [];
      }
    })();
  }, []);

  // Match the opened title on the user's home servers (Jellyfin/Emby/Plex) and
  // append any files found as sources — parity with the Android app, which
  // surfaces home-server media in the same source list as addons.
  const appendHomeServerSources = useCallback((item: MediaItem, season?: number, episode?: number, writeToStore = true) => {
    const generation = sourceGeneration.current;
    const servers = settingsRef.current.streamMacroEnabledMap?.home_server === false ? [] : settingsRef.current.homeServers?.filter(server => settingsRef.current.streamProviderEnabledMap?.[`homeserver:${server.id}`] !== false);
    if (!servers?.length || isAddonNative(item) || isYouTubeItem(item)) return Promise.resolve([] as StreamSource[]);
    return (async () => {
      try {
        const { resolveHomeServerMovieSources, resolveHomeServerEpisodeSources } = await import("../homeserver");
        const target = {
          title: item.title,
          year: item.year ? Number(item.year) || undefined : undefined,
          imdbId: item.imdbId ?? undefined,
          tmdbId: item.tmdbId ?? (item.id > 0 && !item.isHomeServer ? item.id : undefined)
        };
        const sources = season != null && episode != null
          ? await resolveHomeServerEpisodeSources(servers, target, season, episode)
          : await resolveHomeServerMovieSources(servers, target);
        if (!sources.length || (writeToStore && sourceGeneration.current !== generation)) return [];
        if (writeToStore) setStreams((prev) => {
          const seen = new Set(prev.map((s) => s.url ?? s.source));
          const fresh = sources.filter((s) => s.url && !seen.has(s.url));
          return fresh.length ? [...prev, ...fresh] : prev;
        });
        return sources;
      } catch {
        // Best-effort; addon/debrid sources are unaffected on failure.
        return [];
      }
    })();
  }, []);

  // Search the user's connected Telegram account for the opened title and append
  // any matching video files as sources — parity with the Android app, which
  // surfaces Telegram media in the same source list as addons.
  const appendTelegramSources = useCallback((item: MediaItem, season?: number, episode?: number, writeToStore = true) => {
    if (!config.telegramEnabled) return Promise.resolve([] as StreamSource[]);
    const generation = sourceGeneration.current;
    if (item.isHomeServer) return Promise.resolve([] as StreamSource[]);
    return (async () => {
      try {
        const { resolveTelegramSources, isConnected } = await import("@/lib/telegram");
        if (!isConnected()) return [];
        const sources = await resolveTelegramSources(item, season, episode, {
          language: settingsRef.current.language
        });
        if (!sources.length || (writeToStore && sourceGeneration.current !== generation)) return [];
        if (writeToStore) setStreams((prev) => {
          const seen = new Set(prev.map((s) => s.url ?? s.source));
          const fresh = sources.filter((s) => !seen.has(s.url ?? s.source));
          return fresh.length ? [...prev, ...fresh] : prev;
        });
        return sources;
      } catch {
        // Best-effort; addon/debrid sources are unaffected on failure.
        return [];
      }
    })();
  }, []);

  // The Web store used to run add-ons + IPTV concurrently regardless of
  // streamSearchMode. Strict sequential discovery publishes no partial batch:
  // autoplay cannot choose a fast lower-priority integration while AIOStreams
  // is still resolving. Add-ons are searched in their configured list order.
  const findSequentialSources = useCallback(async (
    item: MediaItem,
    season: number | undefined,
    episode: number | undefined,
    generation: number,
    publish: (rows: StreamSource[]) => void,
    writeToStore = true
  ): Promise<StreamSource[]> => {
    const stillCurrent = () => !writeToStore || sourceGeneration.current === generation;
    const installed = addonsRef.current.filter((addon) =>
      addon.enabled !== false &&
      !settingsRef.current.disabledAddonIds?.includes(addon.id) &&
      (!addon.resources?.length || addon.resources.some((resource) =>
        (typeof resource === "string" ? resource : resource.name) === "stream"
      ))
    );
    for (const addon of installed) {
      if (!stillCurrent()) return [];
      // Do not pass a progressive callback. AIOStreams may still be waiting on
      // providers even after its first intermediary update.
      const found = await getStreamsProgressive([addon], item, season, episode).catch(() => [] as StreamSource[]);
      if (!stillCurrent()) return [];
      const playable = found.filter((source) => {
        const url = source.url?.trim() ?? "";
        return !!url && !url.toLowerCase().startsWith("magnet:");
      });
      if (playable.length) {
        publish(found);
        return found;
      }
    }
    // Native add-on and YouTube titles are not alternate IPTV/home-server
    // catalog entries. Only normal TMDB titles can fall back to these sources.
    if (isAddonNative(item) || isYouTubeItem(item)) return [];
    for (const search of [appendVodSources, appendHomeServerSources, appendTelegramSources]) {
      if (!stillCurrent()) return [];
      const found = await search(item, season, episode, false);
      if (!stillCurrent()) return [];
      if (found.some((source) => !!source.url?.trim())) { publish(found); return found; }
    }
    return [];
  }, []);
  // Local-only preflights the home server. Explicit combined modes override the
  // provider waterfall only while a home server is configured and enabled.
  const findSources = useCallback(async (
    item: MediaItem, season: number | undefined, episode: number | undefined,
    generation: number, publish: (rows: StreamSource[]) => void, writeToStore = true
  ): Promise<StreamSource[]> => {
    const settings = settingsRef.current;
    const current = () => !writeToStore || sourceGeneration.current === generation;
    const hasHome = settings.streamMacroEnabledMap?.home_server !== false && settings.homeServers?.some(server =>
      server.enabled && server.url && settings.streamProviderEnabledMap?.[`homeserver:${server.id}`] !== false);
    const eligibleHome = hasHome && !isAddonNative(item) && !isYouTubeItem(item);
    const preference = settings.homeSourcePreference ?? "configured";
    if (eligibleHome && preference === "local_only") {
      const local = await appendHomeServerSources(item, season, episode, false);
      if (!current()) return [];
      if (local.some(source => !!source.url?.trim())) { publish(local); return local; }
    }
    if (settings.streamSearchMode === "sequential" && !(eligibleHome && (preference === "prefer_local" || preference === "equal"))) {
      return findSequentialSources(item, season, episode, generation, publish, writeToStore);
    }
    const extras: StreamSource[] = [];
    let addonRows: StreamSource[] = [];
    const combined = () => {
      const seen = new Set<string>();
      const all = preference === "prefer_local" ? [...extras.filter(s => s.addonId === "home_server"), ...addonRows, ...extras.filter(s => s.addonId !== "home_server")] : [...addonRows, ...extras];
      return all.filter(s => { const key = `${s.addonId ?? s.addonName}|${s.url ?? s.source}`; if (seen.has(key)) return false; seen.add(key); return true; });
    };
    const emit = () => { if (current()) publish(combined()); };
    const supplemental = Promise.allSettled([appendVodSources, appendHomeServerSources, appendTelegramSources].map(async search => {
      const rows = await search(item, season, episode, false);
      extras.push(...rows);
      emit();
    }));
    addonRows = await getStreamsProgressive(addonsRef.current, item, season, episode, rows => { addonRows = rows; emit(); }).catch(() => []);
    emit();
    await supplemental;
    return current() ? combined() : [];
  }, []);
  // openDetails reads the latest rail without re-creating the callback.
  const continueWatchingRef = useRef(continueWatching);
  continueWatchingRef.current = continueWatching;
  const openDetails = useCallback(async (item: MediaItem) => {
    // Kids profiles: a title opens only when its rating fits the profile, whatever the
    // entry point (card, billboard, Continue Watching, a shared link).
    if (kidsLevelOf(activeProfileRef.current)) {
      const gateGeneration = ++sourceGeneration.current;
      const allowed = await isAllowedForProfile(item, activeProfileRef.current, settingsRef.current.language);
      if (sourceGeneration.current !== gateGeneration) return;
      if (!allowed) { setToast("Not available on this kids profile"); return; }
    }
    const generation = ++sourceGeneration.current;
    const publish = (rows: StreamSource[]) => { if (sourceGeneration.current === generation) setStreams(rows); };
    setSelected(item);
    setSelectedEpisode(null);
    // Home-server items carry their own metadata + a direct stream URL — no TMDB.
    if (item.isHomeServer && !item.tmdbId) {
      setSelected(item);
      setStreams(item.homeServerUrl
        ? [{ source: item.title, addonName: "Home Server", quality: "Direct", size: "", url: item.homeServerUrl }]
        : []);
      setBusy("");
      return;
    }
    setBusy("Opening details");
    setStreams([]);
    const priorityConfig = getPriorityConfig(settingsRef.current);
    // Native addon items keep their own (negative) id; their details come from the addon.
    const resolvedId = item.id > 0 || isAddonNative(item) || isYouTubeItem(item) ? item.id : await resolveTmdbId(item).catch(() => null);
    if (sourceGeneration.current !== generation) return;
    if (!resolvedId && !item.isHomeServer) { setBusy(""); setToast("Metadata could not be matched for this title."); return; }
    const detailsTarget = item.isHomeServer && item.tmdbId ? { ...item, id: item.tmdbId } : { ...item, id: resolvedId ?? item.id };
    const detailed = await loadDetails(detailsTarget, priorityConfig).catch(() => item);
    if (sourceGeneration.current !== generation) return;
    // Resume from ANY entry point: a title opened from search or a rail carries
    // no progress, but the Continue Watching row for it does (episode, position).
    const resume = resumeFromContinueWatching(item, continueWatchingRef.current);
    const withResumeEpisode = {
      ...detailed,
      ...(item.isHomeServer ? {
        isHomeServer: true,
        homeServerUrl: item.homeServerUrl,
        homeServerItemId: item.homeServerItemId,
        homeServerId: item.homeServerId,
        homeServerType: item.homeServerType,
        tmdbId: item.tmdbId,
        image: detailed.image || item.image,
        backdrop: detailed.backdrop || item.backdrop
      } : {}),
      seasonNumber: item.seasonNumber ?? resume?.seasonNumber ?? detailed.seasonNumber ?? null,
      episodeNumber: item.episodeNumber ?? resume?.episodeNumber ?? detailed.episodeNumber ?? null,
      episodeTitle: item.episodeTitle ?? resume?.episodeTitle ?? detailed.episodeTitle ?? null,
      progress: item.progress ?? resume?.progress ?? detailed.progress,
      resumePositionSeconds: item.resumePositionSeconds ?? resume?.resumePositionSeconds ?? detailed.resumePositionSeconds,
      durationSeconds: item.durationSeconds ?? resume?.durationSeconds ?? detailed.durationSeconds
    };
    setSelected(withResumeEpisode);
    // Movies fetch sources immediately. Continue-watching TV entries already
    // know their episode, so load that episode's sources without an extra tap.
    if (item.mediaType === "movie") {
      setBusy("Finding sources");
      await findSources(withResumeEpisode, undefined, undefined, generation, publish);
    } else if (withResumeEpisode.seasonNumber != null && withResumeEpisode.episodeNumber != null) {
      setSelectedEpisode({ season: withResumeEpisode.seasonNumber, episode: withResumeEpisode.episodeNumber });
      setBusy("Finding sources");
      await findSources(withResumeEpisode, withResumeEpisode.seasonNumber, withResumeEpisode.episodeNumber, generation, publish);
    }
    if (sourceGeneration.current === generation) setBusy("");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const loadEpisodeStreams = useCallback(async (item: MediaItem, season: number, episode: number) => {
    const generation = ++sourceGeneration.current;
    const publish = (rows: StreamSource[]) => { if (sourceGeneration.current === generation) setStreams(rows); };
    setSelectedEpisode({ season, episode });
    setStreams([]);
    setBusy("Finding sources");

    const found = await findSources(item, season, episode, generation, publish);
    if (sourceGeneration.current !== generation) return [];
    setBusy("");
    return found;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const closeDetails = useCallback(() => {
    sourceGeneration.current++;
    playbackGeneration.current++;
    setSelected(null);
    setSelectedEpisode(null);
    setStreams([]);
  }, []);
  return { findSources, mergeStreams, appendVodSources, appendHomeServerSources, appendTelegramSources, continueWatchingRef, openDetails, loadEpisodeStreams, closeDetails };
}
