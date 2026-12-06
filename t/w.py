import base64, json, os, re, sys, time, urllib.parse, urllib.request

TAG = "WWGTR"


def human(n):
    n = float(n)
    for u in ("B", "KB", "MB", "GB"):
        if n < 1024 or u == "GB":
            return ("%.0f %s" if u == "B" else "%.2f %s") % (n, u)
        n /= 1024


def bar(p):
    p = max(0.0, min(1.0, p))
    full = int(p * 16)
    return "█" * full + "░" * (16 - full) + "  %d%%" % int(p * 100)


def clock(s):
    s = int(max(0, s))
    return "%d:%02d:%02d" % (s // 3600, s % 3600 // 60, s % 60) if s >= 3600 else "%d:%02d" % (s // 60, s % 60)


def tg(method, **data):
    req = urllib.request.Request("https://api.telegram.org/bot%s/%s" % (os.environ["BOT_TOKEN"], method), data=urllib.parse.urlencode(data).encode())
    try:
        return json.load(urllib.request.urlopen(req, timeout=20))
    except Exception:
        return {}


def gh(method, path, body=None):
    req = urllib.request.Request("https://api.github.com/repos/%s%s" % (os.environ["REPO"], path), method=method,
                                 data=json.dumps(body).encode() if body is not None else None,
                                 headers={"Authorization": "Bearer " + os.environ["GH_TOKEN"], "Accept": "application/vnd.github+json"})
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            raw = r.read()
            return json.loads(raw) if raw else {}
    except Exception:
        return {}


BAD = re.compile(r'[\\/:*?"<>|$`\x00-\x1f]')


def clean(n):
    return BAD.sub("_", urllib.parse.unquote(n or "")).strip().strip(".")


VIDEO_SITES = ("youtube.com", "youtu.be", "tiktok.com", "instagram.com", "x.com", "twitter.com", "facebook.com", "fb.watch",
               "vimeo.com", "soundcloud.com", "reddit.com", "twitch.tv", "dailymotion.com", "bilibili.com", "pinterest.com", "threads.net")


def host_of(url):
    h = urllib.parse.urlparse(url).netloc.lower().split("@")[-1].split(":")[0]
    return h[4:] if h.startswith("www.") else h


def on(host, *names):
    return any(host == n or host.endswith("." + n) for n in names)


def resolve(url):
    host = host_of(url)
    p = urllib.parse.urlparse(url)
    if on(host, "mega.nz", "mega.co.nz", "mega.io"):
        return "mega", url
    if on(host, *VIDEO_SITES):
        return "ytdlp", url
    if on(host, "drive.google.com", "docs.google.com"):
        m = re.search(r"/d/([A-Za-z0-9_-]{10,})", p.path) or re.search(r"[?&]id=([A-Za-z0-9_-]{10,})", url)
        if m:
            return "direct", "https://drive.usercontent.google.com/download?id=%s&export=download&confirm=t" % m.group(1)
    if on(host, "dropbox.com"):
        q = dict(urllib.parse.parse_qsl(p.query))
        q["dl"] = "1"
        return "direct", urllib.parse.urlunparse(p._replace(query=urllib.parse.urlencode(q)))
    if on(host, "1drv.ms", "onedrive.live.com"):
        token = base64.urlsafe_b64encode(url.encode()).decode().rstrip("=")
        return "direct", "https://api.onedrive.com/v1.0/shares/u!%s/root/content" % token
    if on(host, "pixeldrain.com"):
        m = re.search(r"/(?:u|api/file)/([A-Za-z0-9]+)", p.path)
        if m:
            return "direct", "https://pixeldrain.com/api/file/%s?download" % m.group(1)
    if on(host, "github.com") and "/blob/" in p.path:
        return "direct", url.replace("/blob/", "/raw/", 1)
    if on(host, "mediafire.com") and "/file" in p.path:
        try:
            page = urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"}), timeout=30).read().decode("utf-8", "ignore")
            m = re.search(r'href="(https?://download[^"]+)"', page)
            if m:
                return "direct", m.group(1)
        except Exception:
            pass
    return "direct", url


def final_name(remote, want):
    remote = clean(remote) or "file"
    m = re.search(r"\.([A-Za-z0-9]{1,10})$", remote)
    ext = m.group(1) if m else ""
    want = (want or "").strip()
    if want:
        stem = remote[: -len(ext) - 1] if ext else remote
        now = time.gmtime(time.time() + 3 * 3600)
        want = want.replace("{name}", stem).replace("{date}", time.strftime("%Y-%m-%d", now)).replace("{time}", time.strftime("%H-%M", now))
        want = clean(want)
    if want and ext:
        suffix = "." + ext.lower()
        while want.lower().endswith(suffix):
            want = want[: -len(suffix)].rstrip(" .")
        want = (want or "file") + "." + ext
    return (want or remote)[:120]


def edit(lines):
    mid = os.environ.get("MSG_ID", "")
    if mid:
        tg("editMessageText", chat_id=os.environ["CHAT_ID"], message_id=mid, text="#%s_wait %s\n" % (TAG, os.environ["REQUEST_ID"]) + "\n".join(lines))


def opts():
    try:
        return json.loads(os.environ.get("OPTS") or "{}")
    except Exception:
        return {}


def is_youtube(url):
    return on(host_of(url), "youtube.com", "youtu.be")


def attempts(url):
    warp = os.path.exists(os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "warp.ok"))
    cookies = os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "cookies.txt")
    alt = ["--extractor-args", "youtube:player_client=tv,web_safari,mweb,default"]
    proxy = ["--proxy", "socks5://127.0.0.1:40000"]
    seq = []
    if os.path.exists(cookies):
        seq.append(("cookies", ["--cookies", cookies]))
        if warp:
            seq.append(("cookies+WARP", ["--cookies", cookies] + proxy))
    if is_youtube(url):
        if warp:
            seq += [("WARP", proxy), ("WARP+clients", proxy + alt)]
        seq += [("direct", []), ("direct+clients", alt)]
    else:
        seq.append(("direct", []))
        if warp:
            seq.append(("WARP", proxy))
    return seq


def run_yt(args, url):
    import subprocess
    errors = []
    for label, extra in attempts(url):
        r = subprocess.run(["yt-dlp", "--no-warnings", "--ignore-config", "--retries", "5", "--socket-timeout", "30"] + extra + args + [url],
                           capture_output=True, text=True)
        if r.returncode == 0:
            return r.stdout, ""
        lines = [l for l in (r.stderr or "").splitlines() if "ERROR" in l] or (r.stderr or "").splitlines()
        msg = (lines[-1] if lines else "failed").replace("ERROR: ", "")
        msg = re.sub(r"\s*(Use --cookies|See  https?://|Also see).*$", "", msg)
        errors.append("%s: %s" % (label, msg[:140]))
    return None, "\n".join(errors)[:900]


def size_for(fmts, h, duration):
    vids = [f for f in fmts if f.get("vcodec") not in (None, "none") and (f.get("height") or 0) <= h and (f.get("height") or 0) > 0]
    auds = [f for f in fmts if f.get("vcodec") in (None, "none") and f.get("acodec") not in (None, "none")]
    def sz(f):
        return f.get("filesize") or f.get("filesize_approx") or ((f.get("tbr") or 0) * 125 * (duration or 0))
    if not vids:
        return 0
    v = max(vids, key=lambda f: ((f.get("height") or 0), sz(f)))
    a = max(auds, key=sz) if auds and v.get("acodec") in (None, "none") else None
    return int(sz(v) + (sz(a) if a else 0))


def info():
    import html
    url = os.environ["SRC"]
    out, err = run_yt(["-J", "--flat-playlist", "--no-playlist"], url)
    if out is None:
        open(os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "reason.txt"), "w").write(err)
        return 1
    d = json.loads(out)
    rid = os.environ["REQUEST_ID"]
    playlist = d.get("_type") == "playlist"
    p = "1" if playlist else "0"
    def cb(choice):
        return "w|%s|%s|%s" % (rid, choice, p)
    rows = []
    lines = []
    title = html.escape((d.get("title") or "")[:180])
    lines.append("<b>%s</b>" % title)
    who = d.get("uploader") or d.get("channel") or ""
    if who:
        lines.append(html.escape(who[:80]))
    if playlist:
        n = d.get("playlist_count") or len(d.get("entries") or [])
        lines.append("قائمة تشغيل: %s مقطع" % n)
        avail = [(h, 0) for h in (1080, 720, 480, 360)]
    else:
        dur = d.get("duration") or 0
        meta = []
        if dur:
            meta.append(clock(dur))
        if d.get("view_count"):
            meta.append("%s مشاهدة" % format(int(d["view_count"]), ","))
        if d.get("upload_date"):
            u = d["upload_date"]
            meta.append("%s-%s-%s" % (u[:4], u[4:6], u[6:]))
        if meta:
            lines.append("   ".join(meta))
        fmts = d.get("formats") or []
        hs = sorted({f.get("height") for f in fmts if f.get("vcodec") not in (None, "none") and f.get("height")}, reverse=True)
        avail = []
        top = max(hs) if hs else 0
        for std in (2160, 1440, 1080, 720, 480, 360, 240):
            near = any(std * 0.85 <= h <= std * 1.15 for h in hs)
            if near or (top and not avail and std <= top):
                avail.append((std, size_for(fmts, int(std * 1.15), dur)))
        avail = avail[:6]
    btns = []
    for h, size in avail:
        label = "%dp" % h + (" · %s" % human(size) if size else "")
        btns.append({"text": label, "callback_data": cb("v%d" % h)})
    for i in range(0, len(btns), 3):
        rows.append(btns[i:i + 3])
    rows.append([{"text": "أعلى جودة", "callback_data": cb("best")}])
    rows.append([{"text": "صوت MP3", "callback_data": cb("mp3")}, {"text": "صوت M4A", "callback_data": cb("m4a")}, {"text": "FLAC", "callback_data": cb("flac")}])
    rows.append([{"text": "بصمة صوتية", "callback_data": cb("voice")}, {"text": "ملف صوتي", "callback_data": cb("afile")}])
    rows.append([{"text": "الغلاف", "callback_data": cb("thumb")}, {"text": "الترجمة", "callback_data": cb("subs")}])
    lines.append('<a href="%s">الرابط</a>   #%s_info %s' % (html.escape(url, quote=True), TAG, rid))
    caption = "\n".join(lines)
    markup = json.dumps({"inline_keyboard": rows})
    thumb = d.get("thumbnail") or ((d.get("thumbnails") or [{}])[-1].get("url") if d.get("thumbnails") else None)
    r = {}
    if thumb:
        r = tg("sendPhoto", chat_id=os.environ["CHAT_ID"], photo=thumb, caption=caption, parse_mode="HTML", reply_markup=markup)
    if not r.get("ok"):
        r = tg("sendMessage", chat_id=os.environ["CHAT_ID"], text=caption, parse_mode="HTML", reply_markup=markup, disable_web_page_preview="true")
    mid = os.environ.get("MSG_ID", "")
    if mid:
        tg("deleteMessage", chat_id=os.environ["CHAT_ID"], message_id=mid)
    return 0 if r.get("ok") else 1


def ytdlp():
    url, dl = os.environ["SRC"], os.environ["DL"]
    q = os.environ.get("QUALITY") or "best"
    o = opts()
    args = ["--no-mtime", "--embed-metadata", "--add-metadata", "--embed-chapters", "--concurrent-fragments", "8",
            "-o", os.path.join(dl, "%(playlist_index&{} - |)s%(title).90B.%(ext)s")]
    # entiny: yt-dlp's own downloader keeps the site's session cookies, which tiktok and instagram need; aria2c loses them
    args += ["--http-chunk-size", "10M"]
    args += ["--yes-playlist"] if o.get("playlist") else ["--no-playlist"]
    if o.get("items"):
        args += ["--playlist-items", str(o["items"])]
    if o.get("sponsor") and is_youtube(url):
        args += ["--sponsorblock-remove", "sponsor,selfpromo,intro,outro,interaction,preview"]
    if o.get("clip"):
        args += ["--download-sections", "*" + str(o["clip"]), "--force-keyframes-at-cuts"]
    langs = o.get("langs") or "ar.*,en.*"
    if q.startswith("v") and q[1:].isdigit():
        h = q[1:]
        args += ["-f", "bv*[height<=%s]+ba/b[height<=%s]/bv*+ba/b" % (h, h), "-S", "vcodec:h264,res,acodec:m4a", "--merge-output-format", "mp4", "--embed-thumbnail"]
    elif q == "best":
        args += ["-f", "bv*+ba/b", "-S", "res,fps,vcodec:h264,acodec:m4a", "--merge-output-format", "mp4", "--embed-thumbnail"]
    elif q in ("mp3", "m4a", "flac", "opus", "afile", "voice", "audio"):
        fmt = {"afile": "mp3", "voice": "opus", "audio": "mp3"}.get(q, q)
        args += ["-f", "ba/b", "-x", "--audio-format", fmt, "--audio-quality", "0"]
        if fmt in ("mp3", "m4a", "flac"):
            args += ["--embed-thumbnail"]
    elif q == "thumb":
        args += ["--skip-download", "--write-thumbnail", "--convert-thumbnails", "jpg"]
    elif q == "subs":
        args += ["--skip-download", "--write-subs", "--write-auto-subs", "--sub-langs", langs, "--convert-subs", "srt"]
    if o.get("subs") and q not in ("subs", "thumb") and not q in ("mp3", "m4a", "flac", "opus", "afile", "voice"):
        args += ["--write-subs", "--write-auto-subs", "--sub-langs", langs, "--embed-subs"]
    out, err = run_yt(args, url)
    if out is None:
        open(os.path.join(os.environ.get("RUNNER_TEMP", "/tmp"), "reason.txt"), "w").write(err)
        return 1
    return 0


def main():
    mode, a = sys.argv[1], sys.argv[2:]
    rid = os.environ.get("REQUEST_ID", "")
    if mode == "resolve":
        kind, url = resolve(os.environ["URL"])
        print(kind)
        print(url)
    elif mode == "name":
        print(final_name(os.environ.get("REMOTE", ""), os.environ.get("FILE_NAME", "")))
    elif mode == "start":
        r = tg("sendMessage", chat_id=os.environ["CHAT_ID"], text="⏳ #%s_wait %s\nجارٍ التحضير…" % (TAG, rid))
        print(r.get("result", {}).get("message_id", ""))
    elif mode == "sweep":
        me = os.environ.get("GITHUB_RUN_ID", "")
        removed = 0
        for _ in range(5):
            runs = gh("GET", "/actions/runs?status=completed&per_page=100").get("workflow_runs", [])
            runs = [x for x in runs if str(x.get("id")) != me]
            if not runs:
                break
            for x in runs:
                gh("DELETE", "/actions/runs/%s" % x["id"])
                removed += 1
        print(removed)
    elif mode == "down":
        done, total, speed, elapsed, name = int(a[0]), int(a[1]), float(a[2]), float(a[3]), a[4]
        lines = ["⬇️ التنزيل على GitHub", name]
        if total > 0:
            lines += [bar(done / total), "%s / %s" % (human(done), human(total))]
            if speed > 0:
                lines.append("السرعة: %s/s   المتبقي: %s" % (human(speed), clock((total - done) / speed)))
        else:
            lines.append(human(done))
            if speed > 0:
                lines.append("السرعة: %s/s" % human(speed))
        lines.append("المدة: %s" % clock(elapsed))
        edit(lines)
    elif mode == "up":
        size, elapsed, dspeed, name, part = int(a[0]), float(a[1]), float(a[2]), a[3], a[4]
        lines = ["⬆️ الرفع إلى تيليجرام", name]
        if part:
            lines.append("الجزء " + part)
        lines += ["الحجم: %s" % human(size), "متوسط سرعة التنزيل: %s/s" % human(dspeed), "مدة الرفع حتى الآن: %s" % clock(elapsed)]
        edit(lines)
    elif mode == "done":
        size, dsec, usec, name, parts = int(a[0]), float(a[1]), float(a[2]), a[3], int(a[4])
        lines = ["✅ اكتمل", name, bar(1.0), "الحجم: %s" % human(size)]
        if parts > 1:
            lines.append("قُسّم إلى %d أجزاء (7z)" % parts)
        lines += ["التنزيل: %s بمتوسط %s/s" % (clock(dsec), human(size / max(dsec, 0.1))),
                  "الرفع: %s بمتوسط %s/s" % (clock(usec), human(size / max(usec, 0.1)))]
        edit(lines)
    elif mode == "info":
        sys.exit(info())
    elif mode == "ytdlp":
        sys.exit(ytdlp())
    elif mode == "fail":
        reason = " ".join(a)
        edit(["❌ " + reason])
        tg("sendMessage", chat_id=os.environ["CHAT_ID"], text="#%s_fail %s\n%s" % (TAG, rid, reason))


if __name__ == "__main__":
    main()
