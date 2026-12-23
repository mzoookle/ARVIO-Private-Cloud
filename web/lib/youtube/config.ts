"use client";
import { browserSelfhostRuntimeConfig } from "../selfhostRuntimeConfig";
import { useSyncExternalStore } from "react";
import { normalizeYoutubeOrigin } from "./provider";

// Missing preference inherits the public deployment origin. Empty explicitly disables.
export function defaultYoutubeOrigin(): string {
  const runtime = browserSelfhostRuntimeConfig();
  return normalizeYoutubeOrigin(runtime ? runtime.invidiousOrigin : process.env.NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL) ?? "";
}
const key = "arvio.web.youtube.invidious-origin.v1";
const changed = "arvio:youtube-origin-changed";
function read() {
  if (typeof window === "undefined") return "";
  try {
    const saved=window.localStorage.getItem(key);
    return saved===null?defaultYoutubeOrigin():normalizeYoutubeOrigin(saved)??"";
  } catch { return ""; }
}
function subscribe(notify: () => void) {
  const storage = (e: StorageEvent) => { if (e.key === key || e.key === null) notify(); };
  window.addEventListener("storage", storage);
  window.addEventListener(changed, notify);
  return () => { window.removeEventListener("storage", storage); window.removeEventListener(changed, notify); };
}
export function useYoutubeOrigin() { return useSyncExternalStore(subscribe, read, () => ""); }
export function saveYoutubeOrigin(value: string) {
  const origin = value.trim() ? normalizeYoutubeOrigin(value) : "";
  if (origin === null) throw new Error("Invalid Invidious origin");
  window.localStorage.setItem(key, origin); // Preserve an explicit disable even when a default exists.
  window.dispatchEvent(new Event(changed));
}
