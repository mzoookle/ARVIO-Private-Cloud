/*! Modified by the ARVIO Private Cloud contributors from upstream ARVIO. */
/** Public application configuration only. API keys and OAuth secrets must never
 * enter this object: it is sent to every browser visiting an independent install.
 * Deployment mode remains a build-time choice, not a runtime/visitor override. */
export interface SelfhostRuntimeConfig {
  traktClientId: string;
  simklClientId: string;
  simklV2ClientId: string;
  telegramApiId: string;
  telegramApiHash: string;
  resolverUrl: string;
  authPortalUrl: string;
  publicCloudUrl: string;
  invidiousOrigin: string;
  sponsorBlockOrigin: string;
}

declare global {
  interface Window {
    __ARVIO_SELFHOST_CONFIG__?: SelfhostRuntimeConfig;
  }
}

function publicId(value: unknown): string {
  return typeof value === "string" && /^[A-Za-z0-9._-]{1,256}$/.test(value) &&
    !value.toLowerCase().startsWith("your-") && value.toLowerCase() !== "disabled" ? value : "";
}

function publicResolver(value: unknown): string {
  if (typeof value !== "string" || value.length > 2048 || !value || value !== value.trim()) return "";
  try {
    const url = new URL(value);
    if (url.username || url.password || url.search || url.hash) return "";
    if (url.protocol !== "https:" && !(url.protocol === "http:" && url.hostname === "localhost")) return "";
    return url.href.replace(/\/+$/, "");
  } catch {
    return "";
  }
}

// Only explicit, public HTTPS endpoints may enter the bootstrap. YouTube services
// accept origins only. Public cloud and portal overrides may include a base path.
function publicHttps(value: unknown, originOnly = false): string {
  if (typeof value !== "string" || value.length > 2048 ||
      !/^https:\/\/[^/]/i.test(value) || /[\\\s?#@]/.test(value)) return "";
  if (originOnly && !/^https:\/\/[^/]+\/?$/i.test(value)) return "";
  try {
    const url = new URL(value);
    if (url.username || url.password || url.protocol !== "https:") return "";
    return originOnly ? url.origin : url.href.replace(/\/+$/, "");
  } catch { return ""; }
}

// The private image can restore an existing session at module initialization,
// even before the optional runtime script arrives. Local-only builds stay local.
export function privateBrowserEndpoint(kind: "authPortalUrl" | "publicCloudUrl"): string {
  if (process.env.NEXT_PUBLIC_SELF_HOSTED !== "true" || typeof window === "undefined") return "";
  const override = browserSelfhostRuntimeConfig()?.[kind];
  if (override) return override;
  if (process.env.NEXT_PUBLIC_ARVIO_PRIVATE_DISTRIBUTION !== "true") return "";
  const origin = publicHttps(window.location?.origin, true);
  return origin ? origin + (kind === "authPortalUrl" ? "/portal" : "/api/cloud") : "";
}

export function normalizeSelfhostRuntimeConfig(value: Partial<SelfhostRuntimeConfig>): SelfhostRuntimeConfig {
  const id = typeof value.telegramApiId === "string" && /^[1-9]\d{0,9}$/.test(value.telegramApiId) &&
    Number(value.telegramApiId) <= 2147483647 ? value.telegramApiId : "";
  const hash = typeof value.telegramApiHash === "string" && /^[a-f0-9]{32}$/i.test(value.telegramApiHash) ? value.telegramApiHash : "";
  return {
    traktClientId: publicId(value.traktClientId),
    simklClientId: publicId(value.simklClientId),
    simklV2ClientId: publicId(value.simklV2ClientId),
    telegramApiId: id && hash ? id : "",
    telegramApiHash: id && hash ? hash : "",
    authPortalUrl: publicHttps(value.authPortalUrl),
    publicCloudUrl: publicHttps(value.publicCloudUrl),
    invidiousOrigin: publicHttps(value.invidiousOrigin, true),
    sponsorBlockOrigin: publicHttps(value.sponsorBlockOrigin, true),
    resolverUrl: publicResolver(value.resolverUrl)
  };
}

export function browserSelfhostRuntimeConfig(): SelfhostRuntimeConfig | undefined {
  if (process.env.NEXT_PUBLIC_SELF_HOSTED !== "true" || typeof window === "undefined") return undefined;
  // If the runtime endpoint is blocked/unavailable, do not silently reuse IDs
  // from a stale source build. Core local profiles still work without trackers.
  const value = window.__ARVIO_SELFHOST_CONFIG__;
  return normalizeSelfhostRuntimeConfig(value && typeof value === "object" ? value : {});
}

/** Must be called from the server only. Deliberately list fields rather than
 * serializing process.env, even if a deployment contains hosted credentials. */
export function serverSelfhostRuntimeConfig(env: Record<string, string | undefined>): SelfhostRuntimeConfig {
  const base = publicHttps(env.ARVIO_PUBLIC_ORIGIN, true);
  // ARVIO_PRIVATE_CLOUD_URL belongs exclusively to the server-to-server proxy.
  return normalizeSelfhostRuntimeConfig({
    authPortalUrl: env.ARVIO_AUTH_PORTAL_URL || env.NEXT_PUBLIC_ARVIO_AUTH_PORTAL_URL || (base && base + "/portal"),
    publicCloudUrl: env.ARVIO_PUBLIC_CLOUD_URL || env.NEXT_PUBLIC_ARVIO_PRIVATE_CLOUD_URL || (base && base + "/api/cloud"),
    invidiousOrigin: env.YOUTUBE_DEFAULT_INVIDIOUS_URL || env.NEXT_PUBLIC_YOUTUBE_DEFAULT_INVIDIOUS_URL,
    sponsorBlockOrigin: env.YOUTUBE_DEFAULT_SPONSORBLOCK_URL || env.NEXT_PUBLIC_YOUTUBE_DEFAULT_SPONSORBLOCK_URL,
    traktClientId: env.TRAKT_CLIENT_ID || env.NEXT_PUBLIC_TRAKT_CLIENT_ID || "",
    simklClientId: env.SIMKL_CLIENT_ID || env.NEXT_PUBLIC_SIMKL_CLIENT_ID || "",
    simklV2ClientId: env.SIMKL_V2_CLIENT_ID || env.NEXT_PUBLIC_SIMKL_V2_CLIENT_ID || "",
    telegramApiId: env.TELEGRAM_API_ID || env.NEXT_PUBLIC_TELEGRAM_API_ID || "",
    telegramApiHash: env.TELEGRAM_API_HASH || env.NEXT_PUBLIC_TELEGRAM_API_HASH || "",
    resolverUrl: env.ARVIO_RESOLVER_URL || env.NEXT_PUBLIC_ARVIO_RESOLVER_URL || ""
  });
}
