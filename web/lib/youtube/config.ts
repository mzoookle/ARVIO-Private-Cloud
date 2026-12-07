"use client";
import { useSyncExternalStore } from "react";
import { normalizeYoutubeOrigin } from "./provider";

// Device-local opt-in. No credentials, no remote fallback and no account data.
const key = "arvio.web.youtube.invidious-origin.v1";
const changed = "arvio:youtube-origin-changed";
function read() {
  if (typeof window === "undefined") return "";
  try { return normalizeYoutubeOrigin(window.localStorage.getItem(key)) ?? ""; } catch { return ""; }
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
  if (origin) window.localStorage.setItem(key, origin);
  else window.localStorage.removeItem(key);
  window.dispatchEvent(new Event(changed));
}
