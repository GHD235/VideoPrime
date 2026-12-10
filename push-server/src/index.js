// VideoPrime push server (Cloudflare Worker + one Durable Object with SQLite).
//
// YouTube tells the server about each upload through WebSub, Twitch about each stream that
// starts through EventSub; the server passes it on to the phones with Firebase Cloud Messaging,
// one topic per channel. It only knows which public channels are watched, never by whom: the
// phones subscribe to the topics with Firebase and tell the server the list of channels.

import { DurableObject } from "cloudflare:workers";
import {
  MAX_TWITCH,
  MAX_YOUTUBE,
  fcmMessage,
  hmacHex,
  isFreshTimestamp,
  isRecent,
  parseRegistration,
  parseYouTubeAtom,
  safeEqual,
  SYNC_MAX_BODY,
  deviceName,
  newSyncCode,
  normalizeSyncCode,
  parseSyncPush,
  randomToken,
  serviceAccountJwt,
  sha256Hex,
  syncTopic,
  twitchTopic,
  verifyEventSub,
  verifyWebSub,
  youtubeFeedUrl,
  youtubeTopic,
} from "./lib.js";

const HUB_URL = "https://pubsubhubbub.appspot.com/subscribe";
const DAY = 24 * 3600 * 1000;
const HOUR = 3600 * 1000;
/** A channel no phone asked for in this long is forgotten. */
const STALE_MS = 30 * DAY;
/** The free plan allows 50 outgoing requests per invocation: maintenance stays below. */
const BUDGET = 40;
const MAX_BODY = 200_000;
const UPDATES_TOPIC = "vp_updates";
// the repository was renamed from VideoPrime to PulsePlay: both addresses are ours
const RELEASE_PREFIXES = [
  "https://github.com/GHD235/PulsePlay/releases/download/",
  "https://github.com/GHD235/VideoPrime/releases/download/",
];
/** A hub may not set a lease longer than this (a forged verification could, otherwise). */
const MAX_LEASE_SECONDS = 11 * 24 * 3600;
/** Registrations per address and hour (kept in memory only). */
const MAX_REGISTER_PER_HOUR = 20;
/** Twitch pushes sent per alarm (each may take 4 outgoing requests). */
const PENDING_PER_ALARM = 3;
/** How often the server asks Twitch whether its subscriptions still work. */
const TWITCH_CHECK_MS = 6 * HOUR;
/** A linking code works this long, once. */
const SYNC_CODE_MS = 10 * 60 * 1000;
/** Tries at typing a linking code per address and hour (kept in memory only). */
const MAX_JOIN_PER_HOUR = 20;
/** Items per pull page. */
const SYNC_PAGE = 500;
/** Groups and devices each address may create per hour (kept in memory only). */
const MAX_CREATE_PER_HOUR = 10;

export default {
  async fetch(request, env) {
    return hub(env).fetch(request);
  },

  async scheduled(controller, env, ctx) {
    ctx.waitUntil(hub(env).maintain());
  },
};

function hub(env) {
  return env.HUB.get(env.HUB.idFromName("main"));
}

const text = (body, status = 200) =>
  status === 204
    ? new Response(null, { status })
    : new Response(body, { status, headers: { "content-type": "text/plain; charset=utf-8" } });
const json = (body, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

export class Hub extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS yt (
        channel TEXT PRIMARY KEY, last_seen INTEGER NOT NULL, state TEXT NOT NULL,
        lease_until INTEGER NOT NULL DEFAULT 0, asked_at INTEGER NOT NULL DEFAULT 0);
      CREATE TABLE IF NOT EXISTS tw (
        login TEXT PRIMARY KEY, last_seen INTEGER NOT NULL, state TEXT NOT NULL,
        user_id TEXT, sub_id TEXT, asked_at INTEGER NOT NULL DEFAULT 0);
      CREATE TABLE IF NOT EXISTS seen (key TEXT PRIMARY KEY, at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT NOT NULL, exp INTEGER NOT NULL DEFAULT 0);
      CREATE TABLE IF NOT EXISTS tw_pending (
        id TEXT PRIMARY KEY, login TEXT NOT NULL, name TEXT NOT NULL, user_id TEXT NOT NULL,
        at INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS sync_group (
        id TEXT PRIMARY KEY, version INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS sync_device (
        token_hash TEXT PRIMARY KEY, grp TEXT NOT NULL, id TEXT NOT NULL, name TEXT NOT NULL,
        created INTEGER NOT NULL, last_seen INTEGER NOT NULL);
      CREATE TABLE IF NOT EXISTS sync_item (
        grp TEXT NOT NULL, kind TEXT NOT NULL, key TEXT NOT NULL, value TEXT,
        version INTEGER NOT NULL, device TEXT NOT NULL, PRIMARY KEY (grp, kind, key));
      CREATE INDEX IF NOT EXISTS sync_item_version ON sync_item (grp, version);
      CREATE TABLE IF NOT EXISTS sync_code (
        code TEXT PRIMARY KEY, grp TEXT NOT NULL, exp INTEGER NOT NULL);
    `);
    this.maintaining = false;
    this.registrations = new Map();
    this.joins = new Map();
    this.creations = new Map();
  }

  // region small storage helpers
  get(k) {
    const row = this.sql.exec("SELECT v, exp FROM kv WHERE k = ?", k).toArray()[0];
    return row && (row.exp === 0 || row.exp > Date.now()) ? row.v : null;
  }

  put(k, v, exp = 0) {
    this.sql.exec(
      "INSERT INTO kv (k, v, exp) VALUES (?, ?, ?) ON CONFLICT(k) DO UPDATE SET v = excluded.v, exp = excluded.exp",
      k,
      v,
      exp,
    );
  }

  /** Remembers a key; false if it was already there (a repeated message). */
  firstTime(key) {
    const done = this.sql.exec("SELECT 1 FROM seen WHERE key = ?", key).toArray().length > 0;
    if (!done) this.sql.exec("INSERT INTO seen (key, at) VALUES (?, ?)", key, Date.now());
    return !done;
  }

  count(query, ...args) {
    return this.sql.exec(query, ...args).one().n;
  }
  // endregion

  // region secrets
  account() {
    if (!this.env.FCM_SERVICE_ACCOUNT) return null;
    try {
      return JSON.parse(this.env.FCM_SERVICE_ACCOUNT);
    } catch {
      return null;
    }
  }

  twitchConfigured() {
    return Boolean(this.env.TWITCH_CLIENT_ID && this.env.TWITCH_CLIENT_SECRET);
  }

  /** The secrets YouTube and Twitch sign with, derived from the keys the server already has. */
  async websubSecret() {
    return (await sha256Hex("videoprime-websub:" + this.account().private_key)).slice(0, 40);
  }

  async eventsubSecret() {
    return (await sha256Hex("videoprime-eventsub:" + this.env.TWITCH_CLIENT_SECRET)).slice(0, 40);
  }

  /** Signs a channel's callback address: only the hub, which got it from us, knows it. */
  async callbackKey(channel) {
    return (await hmacHex("SHA-256", await this.websubSecret(), "callback:" + channel)).slice(0, 32);
  }
  // endregion

  async fetch(request) {
    const url = new URL(request.url);
    try {
      // a body is read whole before its size is checked: a huge one is refused by its header
      const length = Number(request.headers.get("content-length") || "0");
      if (length > SYNC_MAX_BODY) return text("Too large", 413);
      if (url.pathname === "/" || url.pathname === "/status") {
        return this.status(await this.isApp(request));
      }
      if (url.pathname === "/register" && request.method === "POST") {
        return await this.register(request, url);
      }
      if (url.pathname === "/websub/yt") {
        return request.method === "GET"
          ? await this.websubVerify(url)
          : await this.websubNotify(request, url);
      }
      if (url.pathname === "/release" && request.method === "POST") {
        return await this.release(request);
      }
      if (url.pathname === "/eventsub" && request.method === "POST") {
        return await this.eventsub(request);
      }
      if (url.pathname.startsWith("/sync/")) return await this.sync(request, url);
      return text("Not found", 404);
    } catch (e) {
      console.error("request failed", url.pathname, e?.stack || e);
      return text("Error", 500);
    }
  }

  /**
   * The app and the owner's workflows carry a key that comes from the Firebase key the server
   * has (as for /release): what adds channels, creates sync groups or shows what is watched
   * needs it. It is inside the APK, but stops anyone who only knows the public address.
   */
  async isApp(request) {
    const account = this.account();
    if (!account) return false;
    this.appKey ??= await sha256Hex("videoprime-app:" + account.private_key);
    return safeEqual(request.headers.get("x-app-key") || "", this.appKey);
  }

  status(full) {
    // eight counts each time: kept for a minute (the address is public, crawlers ask for "/")
    const now = Date.now();
    if (!this.statusCache || now - this.statusCache.at > 60_000) {
      this.statusCache = { at: now, body: this.statusBody() };
    }
    if (full) return json(this.statusCache.body);
    const { ok, firebase, twitch, youtubeChannels, youtubeSubscribed, twitchChannels,
      twitchSubscribed } = this.statusCache.body;
    return json({ ok, firebase, twitch, youtubeChannels, youtubeSubscribed, twitchChannels,
      twitchSubscribed });
  }

  statusBody() {
    return ({
      ok: true,
      firebase: this.account() !== null,
      twitch: this.twitchConfigured(),
      youtubeChannels: this.count("SELECT COUNT(*) AS n FROM yt"),
      youtubeSubscribed: this.count("SELECT COUNT(*) AS n FROM yt WHERE state = 'ok'"),
      twitchChannels: this.count("SELECT COUNT(*) AS n FROM tw"),
      twitchSubscribed: this.count("SELECT COUNT(*) AS n FROM tw WHERE sub_id IS NOT NULL"),
      lastPush: this.get("last_push"),
      lastPushVideo: this.get("last_push_info"),
      lastShortSkipped: this.get("last_short"),
      lastTwitchEvent: this.get("last_tw_event"),
      lastTwitchPush: this.get("last_tw_push"),
      twitchCheck: JSON.parse(this.get("tw_check_info") || "null"),
      syncGroups: this.count("SELECT COUNT(*) AS n FROM sync_group"),
      syncDevices: this.count("SELECT COUNT(*) AS n FROM sync_device"),
      syncItems: this.count("SELECT COUNT(*) AS n FROM sync_item"),
    });
  }

  // region registration
  async register(request, url) {
    if (!this.allowRegistration(request.headers.get("cf-connecting-ip") || "")) {
      return text("Too many requests", 429);
    }
    const body = await request.text();
    if (body.length > MAX_BODY) return text("Too large", 413);
    let parsed;
    try {
      parsed = parseRegistration(JSON.parse(body));
    } catch {
      parsed = null;
    }
    if (!parsed) return text("Bad request", 400);
    // without the app's key only channels already watched are kept alive (an old APK does that
    // too): anyone else could fill the server with made-up channels and the owner's new ones
    // would no longer fit
    const app = await this.isApp(request);
    // the maintenance (a cron, without a request) needs the public address for the callbacks
    if (app && url.protocol === "https:") this.put("origin", url.origin);

    const now = Date.now();
    let ytRoom = MAX_YOUTUBE - this.count("SELECT COUNT(*) AS n FROM yt");
    for (const channel of parsed.youtube) {
      const known = this.count("SELECT COUNT(*) AS n FROM yt WHERE channel = ?", channel) > 0;
      if (known) {
        this.sql.exec("UPDATE yt SET last_seen = ? WHERE channel = ?", now, channel);
      } else if (app && ytRoom-- > 0) {
        this.sql.exec("INSERT INTO yt (channel, last_seen, state) VALUES (?, ?, 'new')", channel, now);
      }
    }
    let twRoom = MAX_TWITCH - this.count("SELECT COUNT(*) AS n FROM tw");
    for (const login of parsed.twitch) {
      const known = this.count("SELECT COUNT(*) AS n FROM tw WHERE login = ?", login) > 0;
      if (known) {
        this.sql.exec("UPDATE tw SET last_seen = ? WHERE login = ?", now, login);
      } else if (app && twRoom-- > 0) {
        this.sql.exec("INSERT INTO tw (login, last_seen, state) VALUES (?, ?, 'new')", login, now);
      }
    }
    // the new channels are subscribed right away, not at the next cron
    await this.ctx.storage.setAlarm(now + 1000);
    return json({ ok: true, youtube: parsed.youtube.length, twitch: parsed.twitch.length });
  }

  allowRegistration(address) {
    const now = Date.now();
    for (const [key, entry] of this.registrations) {
      if (now - entry.since > HOUR) this.registrations.delete(key);
    }
    if (this.registrations.size > 10_000) this.registrations.clear();
    const entry = this.registrations.get(address) ?? { since: now, count: 0 };
    entry.count++;
    this.registrations.set(address, entry);
    return entry.count <= MAX_REGISTER_PER_HOUR;
  }

  async alarm() {
    const spent = await this.sendPendingTwitch();
    await this.maintain(spent);
    // last: maintain() may have set its own alarm a minute away, the pushes go first
    if (this.count("SELECT COUNT(*) AS n FROM tw_pending") > 0) {
      await this.ctx.storage.setAlarm(Date.now() + 1000);
    }
  }
  // endregion

  // region YouTube (WebSub)
  async websubVerify(url) {
    const channel = url.searchParams.get("ch") || "";
    const mode = url.searchParams.get("hub.mode");
    const topic = url.searchParams.get("hub.topic");
    const challenge = url.searchParams.get("hub.challenge") || "";
    if (topic !== youtubeFeedUrl(channel) || !this.account()) return text("Unknown topic", 404);
    if (!safeEqual(url.searchParams.get("k") || "", await this.callbackKey(channel))) {
      return text("Bad key", 403);
    }
    const row = this.sql.exec("SELECT state FROM yt WHERE channel = ?", channel).toArray()[0];
    const known = row !== undefined;
    if (mode === "subscribe") {
      // only what this server asked for (a new subscription or a renewal)
      if (!known || row.state === "new") return text("Not asked", 404);
      const lease = Math.min(
        Number(url.searchParams.get("hub.lease_seconds")) || 5 * 24 * 3600,
        MAX_LEASE_SECONDS,
      );
      this.sql.exec(
        "UPDATE yt SET state = 'ok', lease_until = ? WHERE channel = ?",
        Date.now() + lease * 1000,
        channel,
      );
      return text(challenge);
    }
    if (mode === "unsubscribe") return known ? text("Still watched", 404) : text(challenge);
    if (mode === "denied") {
      console.warn("WebSub denied", channel, url.searchParams.get("hub.reason"));
      this.sql.exec("UPDATE yt SET state = 'new' WHERE channel = ?", channel);
    }
    return text("");
  }

  async websubNotify(request, url) {
    const channel = url.searchParams.get("ch") || "";
    const body = await request.text();
    if (body.length > MAX_BODY || !this.account()) return text("", 204);
    if (!(await verifyWebSub(await this.websubSecret(), body, request.headers.get("x-hub-signature")))) {
      return text("Bad signature", 403);
    }
    const now = Date.now();
    for (const video of parseYouTubeAtom(body)) {
      // an edit of an old video comes the same way as an upload: only recent ones are news
      if (video.channelId !== channel || !isRecent(video.published, now)) continue;
      if (!this.firstTime("yt:" + video.videoId)) continue;
      // Shorts are not told (the user does not want them)
      if (video.link.includes("/shorts/") || (await this.isShort(video.videoId))) {
        this.put("last_short", `${video.videoId} ${video.published}`);
        console.log("Short not told", channel, video.videoId);
        continue;
      }
      const sent = await this.send(
        youtubeTopic(channel),
        { t: "yt", c: channel, v: video.videoId, n: video.title, a: video.author, p: video.published },
        6 * 3600,
      );
      // not sent: a repetition of the notification (or a later edit) may try again
      if (!sent) {
        this.sql.exec("DELETE FROM seen WHERE key = ?", "yt:" + video.videoId);
      } else {
        // to see how long it took: published by YouTube, told to the phones
        this.put("last_push_info", `${video.videoId} published ${video.published} sent ${new Date().toISOString()}`);
      }
    }
    return text("", 204);
  }

  /**
   * YouTube answers /shorts/<id> itself for a Short and redirects a normal video to /watch.
   * Unknown (a consent page, an error): not a Short, so that no video is lost.
   */
  async isShort(videoId) {
    try {
      const response = await fetch(`https://www.youtube.com/shorts/${videoId}`, {
        method: "HEAD",
        redirect: "manual",
        headers: { cookie: "SOCS=CAI", "user-agent": "Mozilla/5.0" },
      });
      return response.status === 200;
    } catch {
      return false;
    }
  }

  async websub(mode, channel) {
    const origin = this.get("origin");
    const form = new URLSearchParams({
      "hub.callback": `${origin}/websub/yt?ch=${channel}&k=${await this.callbackKey(channel)}`,
      "hub.topic": youtubeFeedUrl(channel),
      "hub.mode": mode,
      "hub.verify": "async",
      "hub.lease_seconds": String(10 * 24 * 3600),
    });
    if (mode === "subscribe") form.set("hub.secret", await this.websubSecret());
    const response = await fetch(HUB_URL, { method: "POST", body: form });
    if (!response.ok) console.warn("WebSub", mode, channel, response.status, await response.text());
    return response.ok;
  }
  // endregion

  // region new versions of the app

  /**
   * The APK build tells that a new version was published; the phones get it on their updates
   * topic. Only the build knows the key: it comes from the Firebase key both have.
   */
  async release(request) {
    const account = this.account();
    if (!account) return text("", 204);
    const expected = await sha256Hex("videoprime-release:" + account.private_key);
    if (!safeEqual(request.headers.get("x-release-key") || "", expected)) return text("Forbidden", 403);
    let body;
    try {
      body = JSON.parse(await request.text());
    } catch {
      body = null;
    }
    const commit = typeof body?.commit === "string" ? body.commit : "";
    const apk = typeof body?.url === "string" ? body.url : "";
    if (!/^[0-9a-f]{7,40}$/.test(commit) || !RELEASE_PREFIXES.some((p) => apk.startsWith(p))) return text("Bad request", 400);
    const sent = await this.send(UPDATES_TOPIC, { t: "up", c: commit, u: apk }, 2 * 24 * 3600);
    return sent ? text("Sent") : text("Not sent", 502);
  }
  // endregion

  // region Twitch (EventSub)
  async eventsub(request) {
    if (!this.twitchConfigured()) return text("", 204);
    const body = await request.text();
    const id = request.headers.get("twitch-eventsub-message-id");
    const timestamp = request.headers.get("twitch-eventsub-message-timestamp");
    const signature = request.headers.get("twitch-eventsub-message-signature");
    const ok = await verifyEventSub(await this.eventsubSecret(), id, timestamp, body, signature);
    if (!ok || !isFreshTimestamp(timestamp, Date.now())) return text("Bad signature", 403);
    const message = JSON.parse(body);
    const type = request.headers.get("twitch-eventsub-message-type");

    if (type === "webhook_callback_verification") return text(message.challenge);
    if (!this.firstTime("tw-msg:" + id)) return text("", 204);
    if (type === "revocation") {
      const sub = message.subscription;
      console.warn("EventSub revoked", sub?.status, sub?.condition?.broadcaster_user_id);
      // a removed user is looked up again by login (renamed?) a day later; any other reason,
      // the subscription is made again within the hour
      const removed = sub?.status === "user_removed";
      this.sql.exec(
        "UPDATE tw SET sub_id = NULL, state = ?, asked_at = ?, user_id = CASE WHEN ? THEN NULL ELSE user_id END WHERE sub_id = ?",
        removed ? "missing" : "new",
        Date.now(),
        removed ? 1 : 0,
        sub?.id ?? "",
      );
      return text("", 204);
    }
    if (type === "notification" && message.subscription?.type === "stream.online") {
      const event = message.event;
      if (event?.type === "live" && this.firstTime("tw-live:" + event.id)) {
        // Twitch wants its answer at once (late answers count as failures, and too many end
        // the subscription): the push is sent right after, from the alarm
        this.sql.exec(
          "INSERT OR IGNORE INTO tw_pending (id, login, name, user_id, at) VALUES (?, ?, ?, ?, ?)",
          event.id,
          event.broadcaster_user_login ?? "",
          event.broadcaster_user_name ?? "",
          event.broadcaster_user_id ?? "",
          Date.now(),
        );
        this.put("last_tw_event", `${event.broadcaster_user_login} ${new Date().toISOString()}`);
        await this.ctx.storage.setAlarm(Date.now());
      }
    }
    return text("", 204);
  }

  /**
   * Sends the pushes of the streams Twitch told about (a few per alarm: the outgoing requests
   * of one invocation are limited).
   * @returns the outgoing requests used
   */
  async sendPendingTwitch() {
    const rows = this.sql
      .exec("SELECT id, login, name, user_id, at FROM tw_pending ORDER BY at LIMIT ?", PENDING_PER_ALARM)
      .toArray();
    let spent = 0;
    this.twRetryAt ??= new Map();
    for (const row of rows) {
      // a push about a stream that started long ago is no news any more
      if (Date.now() - row.at > 15 * 60 * 1000) {
        this.sql.exec("DELETE FROM tw_pending WHERE id = ?", row.id);
        this.twRetryAt.delete(row.id);
        continue;
      }
      // after a failed send (FCM or Google's token hiccup), a new try every 30 s, not every alarm
      if ((this.twRetryAt.get(row.id) ?? 0) > Date.now()) continue;
      spent += 4; // the stream, the push and maybe both tokens
      let sent = false;
      try {
        const stream = row.user_id ? await this.twitchStream(row.user_id) : null;
        sent = await this.send(
          twitchTopic(row.login),
          { t: "tw", l: row.login, n: row.name, s: stream?.title ?? "", g: stream?.game_name ?? "" },
          15 * 60,
        );
      } catch (error) {
        console.log("Twitch push failed", row.login, String(error));
      }
      if (sent) {
        // deleted only once sent: a failure is tried again (it used to be lost)
        this.sql.exec("DELETE FROM tw_pending WHERE id = ?", row.id);
        this.twRetryAt.delete(row.id);
        this.put("last_tw_push", `${row.login} ${new Date().toISOString()}`);
      } else {
        this.twRetryAt.set(row.id, Date.now() + 30 * 1000);
      }
    }
    return spent;
  }

  async twitchToken() {
    const cached = this.get("twitch_token");
    if (cached) return cached;
    const response = await fetch("https://id.twitch.tv/oauth2/token", {
      method: "POST",
      body: new URLSearchParams({
        client_id: this.env.TWITCH_CLIENT_ID,
        client_secret: this.env.TWITCH_CLIENT_SECRET,
        grant_type: "client_credentials",
      }),
    });
    if (!response.ok) throw new Error(`Twitch token ${response.status}: ${await response.text()}`);
    const token = await response.json();
    this.put("twitch_token", token.access_token, Date.now() + (token.expires_in - 600) * 1000);
    return token.access_token;
  }

  async helix(path, init = {}) {
    const response = await fetch("https://api.twitch.tv/helix/" + path, {
      ...init,
      headers: {
        "client-id": this.env.TWITCH_CLIENT_ID,
        authorization: "Bearer " + (await this.twitchToken()),
        "content-type": "application/json",
      },
    });
    if (response.status === 401) this.put("twitch_token", "", 1);
    return response;
  }

  /** The stream's title and game, to show them in the notification (best effort). */
  async twitchStream(userId) {
    try {
      const response = await this.helix("streams?user_id=" + encodeURIComponent(userId));
      return response.ok ? (await response.json()).data?.[0] : null;
    } catch (e) {
      console.warn("Twitch stream info", e?.message);
      return null;
    }
  }
  // endregion

  // region sync
  // PulsePlay: the user's devices (phone, tablet, TV) form a group. The first one creates it; the
  // others join with a short code shown on one already in it. Each device keeps its own random
  // token (the server only stores its hash). Every change is an item (kind + key → JSON value, or
  // null when deleted) stamped with the group's next version: a device asks for everything after
  // the last version it has, and the last change of an item wins. After a change the group's
  // FCM topic gets a ping (no content), so the other devices fetch it at once.
  async sync(request, url) {
    const ip = request.headers.get("cf-connecting-ip") || "";
    const route = url.pathname.slice("/sync/".length);
    if (route === "create" && request.method === "POST") {
      if (!(await this.isApp(request))) return text("Forbidden", 403);
      if (!this.allow(this.creations, ip, MAX_CREATE_PER_HOUR)) return text("Too many", 429);
      return this.syncCreate(await this.readJson(request));
    }
    if (route === "join" && request.method === "POST") {
      if (!this.allow(this.joins, ip, MAX_JOIN_PER_HOUR)) return text("Too many", 429);
      return this.syncJoin(await this.readJson(request));
    }
    const device = await this.syncDevice(request);
    if (!device) return text("Unknown device", 401);
    if (route === "code" && request.method === "POST") return this.syncCode(device);
    if (route === "push" && request.method === "POST") {
      return await this.syncPush(device, await this.readJson(request));
    }
    if (route === "pull" && request.method === "GET") return this.syncPull(device, url);
    if (route === "devices" && request.method === "GET") return this.syncDevices(device);
    if (route === "leave" && request.method === "POST") {
      this.sql.exec("DELETE FROM sync_device WHERE token_hash = ?", device.token_hash);
      return text("", 204);
    }
    return text("Not found", 404);
  }

  /** At most `max` calls per address and hour. */
  allow(map, ip, max) {
    const now = Date.now();
    const recent = (map.get(ip) || []).filter((t) => now - t < HOUR);
    if (recent.length >= max) return false;
    recent.push(now);
    map.set(ip, recent);
    if (map.size > 10_000) map.clear();
    return true;
  }

  async readJson(request) {
    const body = await request.text();
    if (body.length > SYNC_MAX_BODY) return null;
    try {
      return JSON.parse(body);
    } catch {
      return null;
    }
  }

  async syncDevice(request) {
    const auth = request.headers.get("authorization") || "";
    if (!auth.startsWith("Bearer ") || auth.length > 200) return null;
    const hash = await sha256Hex("sync-token:" + auth.slice(7));
    const device = this.sql
      .exec("SELECT token_hash, grp, id, name, last_seen FROM sync_device WHERE token_hash = ?", hash)
      .toArray()[0];
    if (device && Date.now() - device.last_seen > HOUR) {
      this.sql.exec("UPDATE sync_device SET last_seen = ? WHERE token_hash = ?", Date.now(), hash);
    }
    return device || null;
  }

  async newDevice(group, body) {
    const token = randomToken();
    const id = randomToken(9);
    const now = Date.now();
    this.sql.exec(
      "INSERT INTO sync_device (token_hash, grp, id, name, created, last_seen) VALUES (?, ?, ?, ?, ?, ?)",
      await sha256Hex("sync-token:" + token),
      group,
      id,
      deviceName(body?.device),
      now,
      now,
    );
    return { group, token, device: id, topic: syncTopic(group) };
  }

  async syncCreate(body) {
    const group = randomToken(12).replace(/[^A-Za-z0-9]/g, "x");
    this.sql.exec("INSERT INTO sync_group (id, version, created) VALUES (?, 0, ?)", group, Date.now());
    return json(await this.newDevice(group, body));
  }

  syncCode(device) {
    this.sql.exec("DELETE FROM sync_code WHERE exp < ? OR grp = ?", Date.now(), device.grp);
    let code;
    do {
      code = newSyncCode();
    } while (this.sql.exec("SELECT 1 FROM sync_code WHERE code = ?", code).toArray().length);
    const exp = Date.now() + SYNC_CODE_MS;
    this.sql.exec("INSERT INTO sync_code (code, grp, exp) VALUES (?, ?, ?)", code, device.grp, exp);
    return json({ code, expiresAt: exp });
  }

  async syncJoin(body) {
    const code = normalizeSyncCode(body?.code);
    if (!code) return text("Bad code", 400);
    const row = this.sql
      .exec("SELECT grp FROM sync_code WHERE code = ? AND exp > ?", code, Date.now())
      .toArray()[0];
    if (!row) return text("Unknown code", 404);
    this.sql.exec("DELETE FROM sync_code WHERE code = ?", code);
    return json(await this.newDevice(row.grp, body));
  }

  async syncPush(device, body) {
    const items = parseSyncPush(body);
    if (!items) return text("Bad items", 400);
    let version = this.sql.exec("SELECT version FROM sync_group WHERE id = ?", device.grp).one().version;
    for (const item of items) {
      version++;
      this.sql.exec(
        `INSERT INTO sync_item (grp, kind, key, value, version, device) VALUES (?, ?, ?, ?, ?, ?)
         ON CONFLICT (grp, kind, key) DO UPDATE SET value = excluded.value,
           version = excluded.version, device = excluded.device`,
        device.grp,
        item.kind,
        item.key,
        item.value,
        version,
        device.id,
      );
    }
    this.sql.exec("UPDATE sync_group SET version = ? WHERE id = ?", version, device.grp);
    if (items.length && body.ping !== false) {
      // the others fetch it now; the sender ignores its own ping (a long upload in several parts
      // only pings with its last part)
      // normal priority: no notification follows (see fcmMessage); the devices sync when they wake
      await this.send(syncTopic(device.grp), { t: "sync", v: version, d: device.id }, 3600, "NORMAL");
    }
    return json({ version });
  }

  syncPull(device, url) {
    const since = Math.max(0, Number.parseInt(url.searchParams.get("since") || "0", 10) || 0);
    const version = this.sql.exec("SELECT version FROM sync_group WHERE id = ?", device.grp).one().version;
    const rows = this.sql
      .exec(
        `SELECT kind, key, value, version, device FROM sync_item WHERE grp = ? AND version > ?
         ORDER BY version LIMIT ?`,
        device.grp,
        since,
        SYNC_PAGE + 1,
      )
      .toArray();
    const more = rows.length > SYNC_PAGE;
    const page = rows.slice(0, SYNC_PAGE).map((r) => ({
      kind: r.kind,
      key: r.key,
      value: r.value === null ? null : JSON.parse(r.value),
      version: r.version,
      device: r.device,
    }));
    return json({
      version: more ? page[page.length - 1].version : version,
      more,
      items: page,
    });
  }

  syncDevices(device) {
    const devices = this.sql
      .exec("SELECT id, name, created, last_seen FROM sync_device WHERE grp = ? ORDER BY created", device.grp)
      .toArray()
      .map((d) => ({ id: d.id, name: d.name, created: d.created, lastSeen: d.last_seen, me: d.id === device.id }));
    return json({ devices });
  }
  // endregion

  // region Firebase Cloud Messaging
  async fcmToken() {
    const cached = this.get("fcm_token");
    if (cached) return cached;
    const account = this.account();
    const jwt = await serviceAccountJwt(
      account,
      "https://www.googleapis.com/auth/firebase.messaging",
      Date.now(),
    );
    const response = await fetch(account.token_uri || "https://oauth2.googleapis.com/token", {
      method: "POST",
      body: new URLSearchParams({
        grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
        assertion: jwt,
      }),
    });
    if (!response.ok) throw new Error(`Google token ${response.status}: ${await response.text()}`);
    const token = await response.json();
    this.put("fcm_token", token.access_token, Date.now() + (token.expires_in - 300) * 1000);
    return token.access_token;
  }

  /** @return whether FCM took the message */
  async send(topic, data, ttlSeconds, priority = "HIGH") {
    const account = this.account();
    if (!account) return false;
    try {
      const response = await fetch(
        `https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`,
        {
          method: "POST",
          headers: {
            authorization: "Bearer " + (await this.fcmToken()),
            "content-type": "application/json",
          },
          body: JSON.stringify(fcmMessage(topic, data, ttlSeconds, priority)),
        },
      );
      if (response.status === 401) this.put("fcm_token", "", 1);
      if (!response.ok) {
        console.error("FCM", topic, response.status, await response.text());
        return false;
      }
      this.put("last_push", new Date().toISOString());
      console.log("FCM sent", topic);
      return true;
    } catch (e) {
      console.error("FCM", topic, e?.message);
      return false;
    }
  }
  // endregion

  // region maintenance
  async maintain(spent = 0) {
    if (this.maintaining || !this.get("origin") || !this.account()) return;
    this.maintaining = true;
    const budget = { left: BUDGET - spent };
    try {
      await this.checkSecrets();
      await this.maintainYouTube(budget);
      if (this.twitchConfigured()) {
        await this.maintainTwitch(budget).catch((e) => console.error("Twitch maintenance", e?.message));
      }
      this.sql.exec("DELETE FROM seen WHERE at < ?", Date.now() - 7 * DAY);
      this.sql.exec("DELETE FROM sync_code WHERE exp < ?", Date.now());
    } catch (e) {
      console.error("maintenance failed", e?.stack || e);
    } finally {
      this.maintaining = false;
    }
    // more to do than one invocation may: go on in a minute
    if (budget.left <= 0) await this.ctx.storage.setAlarm(Date.now() + 60 * 1000);
  }

  /**
   * The signing secrets come from the keys: if a key was changed, YouTube and Twitch still sign
   * with the old one, so every subscription is made again.
   */
  async checkSecrets() {
    const twitch = this.twitchConfigured() ? await this.eventsubSecret() : "";
    const hash = await sha256Hex((await this.websubSecret()) + "|" + twitch);
    const before = this.get("secret_hash");
    if (before === hash) return;
    if (before !== null) {
      console.warn("keys changed: subscribing everything again");
      this.sql.exec("UPDATE yt SET state = 'new', asked_at = 0");
      this.sql.exec("UPDATE tw SET sub_id = NULL, asked_at = 0 WHERE sub_id IS NOT NULL");
    }
    this.put("secret_hash", hash);
  }

  async maintainYouTube(budget) {
    const now = Date.now();
    const stale = this.sql
      .exec("SELECT channel, state FROM yt WHERE last_seen < ? LIMIT ?", now - STALE_MS, budget.left)
      .toArray();
    for (const row of stale) {
      this.sql.exec("DELETE FROM yt WHERE channel = ?", row.channel);
      if (row.state !== "new") {
        budget.left--;
        await this.websub("unsubscribe", row.channel);
      }
    }
    // new ones, ones asked an hour ago without an answer, and leases ending within a day
    const due = this.sql
      .exec(
        `SELECT channel FROM yt
         WHERE asked_at < ? AND (state IN ('new', 'asked') OR lease_until < ?)
         ORDER BY asked_at LIMIT ?`,
        now - HOUR,
        now + DAY,
        Math.max(budget.left, 0),
      )
      .toArray();
    for (const row of due) {
      budget.left--;
      // marked before asking: the hub may call back to verify before its answer arrives; a
      // failure (the hub busy) waits an hour too
      this.sql.exec(
        "UPDATE yt SET asked_at = ?, state = CASE state WHEN 'new' THEN 'asked' ELSE state END WHERE channel = ?",
        now,
        row.channel,
      );
      await this.websub("subscribe", row.channel);
    }
  }

  async maintainTwitch(budget) {
    const now = Date.now();
    const stale = this.sql
      .exec("SELECT login, sub_id FROM tw WHERE last_seen < ? LIMIT ?", now - STALE_MS, budget.left)
      .toArray();
    for (const row of stale) {
      if (row.sub_id && row.sub_id !== "exists") {
        if (budget.left <= 0) break; // the rest next time, with their subscription
        budget.left--;
        // forgotten only once Twitch dropped it (or never had it): otherwise it would keep
        // costing and sending events for a channel nobody follows
        let dropped = false;
        try {
          const response = await this.helix(
            "eventsub/subscriptions?id=" + encodeURIComponent(row.sub_id),
            { method: "DELETE" },
          );
          dropped = response.ok || response.status === 404;
        } catch (error) {
          console.log("Could not drop the Twitch subscription of", row.login, String(error));
        }
        if (!dropped) continue;
      }
      this.sql.exec("DELETE FROM tw WHERE login = ?", row.login);
    }

    // the user ids, 100 logins per request (missing ones, renamed or banned, retried daily)
    const unknown = this.sql
      .exec(
        "SELECT login FROM tw WHERE user_id IS NULL AND (state = 'new' OR asked_at < ?) LIMIT 100",
        now - DAY,
      )
      .toArray()
      .map((r) => r.login);
    if (unknown.length > 0 && budget.left > 1) {
      budget.left -= 2; // the token too
      const response = await this.helix(
        "users?" + unknown.map((l) => "login=" + encodeURIComponent(l)).join("&"),
      );
      if (response.ok) {
        const found = new Map((await response.json()).data.map((u) => [u.login, u.id]));
        for (const login of unknown) {
          const id = found.get(login);
          if (id) {
            this.sql.exec("UPDATE tw SET user_id = ?, state = 'new' WHERE login = ?", id, login);
          } else {
            this.sql.exec("UPDATE tw SET state = 'missing', asked_at = ? WHERE login = ?", now, login);
          }
        }
      } else {
        console.warn("Twitch users", response.status, await response.text());
      }
    }

    const origin = this.get("origin");
    await this.checkTwitchSubscriptions(origin, budget);
    const secret = await this.eventsubSecret();
    const pending = this.sql
      .exec(
        "SELECT login, user_id FROM tw WHERE user_id IS NOT NULL AND sub_id IS NULL AND asked_at < ? LIMIT ?",
        now - HOUR,
        Math.max(budget.left, 0),
      )
      .toArray();
    for (const row of pending) {
      budget.left--;
      const response = await this.helix("eventsub/subscriptions", {
        method: "POST",
        body: JSON.stringify({
          type: "stream.online",
          version: "1",
          condition: { broadcaster_user_id: row.user_id },
          transport: { method: "webhook", callback: `${origin}/eventsub`, secret },
        }),
      });
      if (response.ok) {
        const id = (await response.json()).data?.[0]?.id ?? "exists";
        this.sql.exec("UPDATE tw SET sub_id = ?, state = 'ok' WHERE login = ?", id, row.login);
      } else if (response.status === 409) {
        // already there, maybe signed with an older secret: removed, and made again next time
        await this.removeTwitchSubscriptions(row.user_id, origin, budget);
        this.sql.exec("UPDATE tw SET asked_at = 0 WHERE login = ?", row.login);
      } else {
        console.warn("EventSub", row.login, response.status, await response.text());
        this.sql.exec("UPDATE tw SET asked_at = ? WHERE login = ?", now, row.login);
      }
    }
  }
  /**
   * Every few hours, asks Twitch which of our subscriptions really work: one that Twitch turned
   * off (too many failed deliveries, a revocation that never reached us...) still looked fine
   * here, and that channel's streams were never told. Those are made again.
   */
  async checkTwitchSubscriptions(origin, budget) {
    if (this.get("tw_check") || budget.left < 4) return;
    const subs = [];
    let cursor = "";
    for (let page = 0; page < 3 && budget.left > 2; page++) {
      budget.left--;
      const response = await this.helix(
        "eventsub/subscriptions?type=stream.online" + (cursor ? "&after=" + encodeURIComponent(cursor) : ""),
      );
      if (!response.ok) {
        console.warn("EventSub list", response.status, await response.text());
        this.put("tw_check", "1", Date.now() + 15 * 60 * 1000); // tried again later, not at once
        return;
      }
      const body = await response.json();
      subs.push(...(body.data ?? []).filter((sub) => sub.transport?.callback?.startsWith(origin)));
      cursor = body.pagination?.cursor ?? "";
      if (!cursor) break;
    }
    // an incomplete list would make working subscriptions look missing: nothing is changed
    if (cursor) {
      this.put("tw_check", "1", Date.now() + 15 * 60 * 1000);
      return;
    }
    const enabledByUser = new Map(
      subs.filter((sub) => sub.status === "enabled").map((sub) => [sub.condition?.broadcaster_user_id, sub.id]),
    );
    const others = {};
    for (const sub of subs) {
      if (sub.status !== "enabled") others[sub.status] = (others[sub.status] ?? 0) + 1;
    }
    let fixed = 0;
    for (const row of this.sql.exec("SELECT login, user_id, sub_id FROM tw WHERE sub_id IS NOT NULL").toArray()) {
      const working = enabledByUser.get(row.user_id);
      if (working) {
        if (working !== row.sub_id) this.sql.exec("UPDATE tw SET sub_id = ? WHERE login = ?", working, row.login);
        continue;
      }
      // made again in this same maintenance (if Twitch still has the broken one, the 409 removes
      // it and the next maintenance makes it)
      console.warn("EventSub not working for", row.login);
      this.sql.exec("UPDATE tw SET sub_id = NULL, state = 'new', asked_at = 0 WHERE login = ?", row.login);
      fixed++;
    }
    this.put(
      "tw_check_info",
      JSON.stringify({ at: new Date().toISOString(), enabled: enabledByUser.size, notEnabled: others, remade: fixed }),
    );
    this.put("tw_check", "1", Date.now() + TWITCH_CHECK_MS);
  }

  async removeTwitchSubscriptions(userId, origin, budget) {
    if (budget.left <= 0) return;
    budget.left--;
    const response = await this.helix("eventsub/subscriptions?user_id=" + encodeURIComponent(userId));
    if (!response.ok) return;
    for (const sub of (await response.json()).data ?? []) {
      if (sub.type !== "stream.online" || !sub.transport?.callback?.startsWith(origin)) continue;
      if (budget.left-- <= 0) return;
      await this.helix("eventsub/subscriptions?id=" + encodeURIComponent(sub.id), { method: "DELETE" });
    }
  }
  // endregion
}
