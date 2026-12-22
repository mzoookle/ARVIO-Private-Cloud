/*! Modified by the ARVIO Private Cloud contributors from upstream ARVIO. */
"use client";

import { useEffect } from "react";
import { useAppPick } from "@/lib/store";
import { refreshMusicServer, syncMusicProfile } from "@/lib/music/library";
import { pauseMusic, stopMusic } from "@/lib/music/player";
import { MusicPlayerBar } from "./MusicPlayerBar";

/**
 * Mounted by the app shell once the Music tab was opened, and then kept: it follows the profile
 * and language for the music library, pauses music when a video or channel starts, and shows the
 * player on every screen.
 */
export function MusicHost() {
  const { auth, activeProfile, settings, activeStream, activeChannel } = useAppPick("auth", "activeProfile", "settings", "activeStream", "activeChannel");
  useEffect(() => {
    syncMusicProfile(auth?.userId, activeProfile?.id, settings.language || "en-US", settings.homeServers);
  }, [auth?.userId, activeProfile?.id, settings.language, settings.homeServers]);
  // An open browser should pick up changes from another device and retry failed uploads.
  useEffect(() => {
    if (!auth?.userId || !activeProfile?.id) return;
    const refresh = () => { if (document.visibilityState === "visible") void refreshMusicServer(); };
    window.addEventListener("focus", refresh);
    window.addEventListener("online", refresh);
    document.addEventListener("visibilitychange", refresh);
    const timer = window.setInterval(refresh, 60_000);
    return () => {
      window.removeEventListener("focus", refresh);
      window.removeEventListener("online", refresh);
      document.removeEventListener("visibilitychange", refresh);
      window.clearInterval(timer);
    };
  }, [auth?.userId, activeProfile?.id]);
  // Leaving the music library (a kids profile, signing out) stops what was playing.
  useEffect(() => stopMusic, []);
  const videoPlaying = Boolean(activeStream || activeChannel);
  useEffect(() => {
    if (videoPlaying) pauseMusic();
  }, [videoPlaying]);
  return <MusicPlayerBar hidden={videoPlaying} />;
}
