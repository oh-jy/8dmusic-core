"""Login-free quality probe; downloads only the first ~2 MB and verifies with ffprobe."""

import base64
import hashlib
import importlib.machinery
import importlib.util
import json
import random
import re
import subprocess
import sys
import tempfile
import uuid
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8", errors="replace")

import requests

UPSTREAM = Path(sys.argv[1] if len(sys.argv) > 1 else r"C:\Users\oh_jy\AppData\Local\Temp\musicdl-research-20261211\musicdl-master")
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/130.0.0.0 Safari/537.36"
QUERY = "Adele Rolling in the Deep"


def safeextractfromdict(data, keys, default=None):
    current = data
    for key in keys:
        if not isinstance(current, dict) or key not in current:
            return default
        current = current[key]
    return current


def load_utils(path, name):
    source = path.read_text(encoding="utf-8").replace("from .misc import safeextractfromdict", "")
    module = importlib.util.module_from_spec(importlib.machinery.ModuleSpec(name, None))
    namespace = {"safeextractfromdict": safeextractfromdict}
    exec(compile(source, str(path), "exec"), namespace)
    module.__dict__.update(namespace)
    return module


kuwo_utils = load_utils(UPSTREAM / "musicdl/modules/utils/kuwoutils.py", "kuwoutils")
netease_utils = load_utils(UPSTREAM / "musicdl/modules/utils/neteaseutils.py", "neteaseutils")
kugou_utils = load_utils(UPSTREAM / "musicdl/modules/utils/kugouutils.py", "kugouutils")


def log(label, requested, status, detail=""):
    print(f"[{label}] request={requested} status={status} {str(detail)[:240]}".replace("\n", " | "), flush=True)


def ffprobe(path):
    raw = subprocess.check_output(["ffprobe", "-v", "error", "-print_format", "json",
        "-show_format", "-show_streams", str(path)], text=True, encoding="utf-8", errors="replace")
    parsed = json.loads(raw)
    stream = next((item for item in parsed.get("streams", []) if item.get("codec_type") == "audio"), {})
    return {"codec": stream.get("codec_name"), "sample_rate": stream.get("sample_rate"),
            "bits": stream.get("bits_per_raw_sample") or stream.get("bits_per_sample"),
            "stream_bitrate": stream.get("bit_rate"), "duration": parsed.get("format", {}).get("duration")}


def probe(label, requested, url, headers=None):
    if not url or not str(url).startswith("http"):
        log(label, requested, "NO_URL", url)
        return
    try:
        response = requests.get(url, timeout=15, headers={
            "User-Agent": UA, "Range": "bytes=0-2097151", **(headers or {})})
        if response.status_code not in (200, 206):
            log(label, requested, f"HTTP_{response.status_code}",
            response.content.decode("utf-8", errors="replace")[:180])
            return
        suffix = Path(response.url.split("?", 1)[0]).suffix.lower().replace(".", "") or "bin"
        temp = Path(tempfile.gettempdir()) / f"quality-probe-{uuid.uuid4().hex}.{suffix}"
        temp.write_bytes(response.content)
        meta = ffprobe(temp)
        temp.unlink(missing_ok=True)
        meta.update(ext=suffix, partial_size=len(response.content),
                    total_size=int(response.headers.get("Content-Length") or 0))
        log(label, requested, "OK", json.dumps(meta, ensure_ascii=False))
    except Exception as error:
        log(label, requested, "ERROR", f"{type(error).__name__}: {error}")


def get(url, params=None, headers=None):
    return requests.get(url, params=params, timeout=15,
                        headers={"User-Agent": UA, **(headers or {})})


def netease():
    response = requests.post("https://music.163.com/api/cloudsearch/pc", timeout=15, data={
        "s": QUERY, "type": 1, "limit": 30, "offset": 0},
        headers={"User-Agent": UA, "Referer": "https://music.163.com/"})
    songs = response.json()["result"]["songs"]
    song = next((row for row in songs if row.get("fee") == 0), None)
    if not song:
        print("## Netease no fee=0 song in search results")
        return
    print(f"## Netease id={song['id']} title={song['name']}")
    for level in ["standard", "exhigh", "lossless", "hires", "jyeffect", "sky", "dolby", "jymaster"]:
        payload = {"ids": [song["id"]], "level": level,
                   "encodeType": "mp4" if level == "dolby" else "flac",
                   "header": json.dumps({"os": "pc", "appver": "", "osver": "", "deviceId": "pyncm!",
                                         "requestId": random.randint(20000000, 30000000)}),
                   **({"immerseType": "c51"} if level == "sky" else {})}
        params = netease_utils.EapiCryptoUtils.encryptparams(
            url="https://interface3.music.163.com/eapi/song/enhance/player/url/v1", payload=payload)
        response = requests.post("https://interface3.music.163.com/eapi/song/enhance/player/url/v1",
                                 timeout=15, data={"params": params}, cookies={
            "os": "pc", "appver": "", "osver": "", "deviceId": "pyncm!"},
            headers={"User-Agent": UA, "Referer": "https://music.163.com/"})
        data = safeextractfromdict(response.json(), ["data"], [])
        entry = data[0] if data else {}
        if not entry.get("url"):
            log("netease", level, f"CODE_{safeextractfromdict(response.json(), ['code'], '?')}",
                json.dumps(response.json(), ensure_ascii=False)[:220])
        probe("netease", level, entry.get("url"))


def kuwo():
    response = get("http://www.kuwo.cn/search/searchMusicBykeyWord", params={
        "vipver": "1", "client": "kt", "ft": "music", "cluster": "0", "strategy": "2012",
        "encoding": "utf8", "rformat": "json", "mobi": "1", "issubtitle": "1",
        "show_copyright_off": "1", "pn": "0", "rn": "5", "all": QUERY})
    rows = response.json().get("abslist", [])
    if not rows:
        log("kuwo", "search", "EMPTY", response.text[:180])
        return
    row = next((item for item in rows if str(item.get("MUSICRID", "")).startswith("MUSIC_")), rows[0])
    song_id = str(row.get("MUSICRID") or "").removeprefix("MUSIC_")
    print(f"## Kuwo id={song_id} title={row.get('SONGNAME')} pay={row.get('PAY')}")
    for fmt in ["flac", "mp3"]:
        query = (f"user=0&corp=kuwo&source=kwplayer_ar_5.1.0.0_B_jiakong_vh.apk&p2p=1"
                 f"&type=convert_url2&sig=0&format={fmt}&rid={song_id}")
        encoded = kuwo_utils.KuwoMusicClientUtils.encryptquery(query)
        response = get("http://mobi.kuwo.cn/mobi.s?f=kuwo&q=" + encoded,
                       headers={"User-Agent": "okhttp/3.10.0"})
        match = re.search(r"http[^\s$\"]+", response.text)
        log("kuwo", fmt, "OK" if match else "NO_URL", response.text[:220])
        if match:
            probe("kuwo", fmt, match.group(0), {"User-Agent": "okhttp/3.10.0"})


def migu():
    headers = {"Accept": "application/json, text/plain, */*", "Origin": "https://h5.nf.migu.cn",
               "Referer": "https://h5.nf.migu.cn/", "ua": "Android_migu", "version": "6.8.8",
               "channel": "014021I", "subchannel": "014021I"}
    response = get("https://c.musicapp.migu.cn/v1.0/content/search_all.do", params={
        "text": QUERY, "pageNo": 1, "pageSize": 5, "isCopyright": 1, "sort": 1,
        "searchSwitch": json.dumps({"song": 1, "album": 0, "singer": 0, "tagSong": 1, "mvSong": 0, "bestShow": 1})},
        headers=headers)
    songs = [row for row in safeextractfromdict(response.json(), ["songResultData", "result"], [])
             if row.get("contentId") and row.get("copyrightId")]
    if not songs:
        log("migu", "search", "EMPTY", response.text[:180])
        return
    song = songs[0]
    print(f"## Migu id={song['contentId']} title={song.get('name')} copyright={song['copyrightId']}")
    formats = (song.get("rateFormats") or []) + (song.get("newRateFormats") or []) + (song.get("audioFormats") or [])
    seen = set()
    for item in formats:
        fmt, resource = item.get("formatType"), item.get("resourceType")
        if not fmt or fmt in seen or fmt == "Z3D":
            continue
        seen.add(fmt)
        response = get("https://c.musicapp.migu.cn/strategy/listen-url/h5/v2.4", params={
            "contentId": song["contentId"], "copyrightId": song["copyrightId"], "resourceType": resource,
            "netType": "01", "toneFlag": fmt, "scene": "", "lowerQualityContentId": song["contentId"]},
            headers=headers | {"Content-Type": "application/json;charset=UTF-8", "birth": "h5page", "signature": "1"})
        raw = response.content
        if response.headers.get("signature") == "1" or raw.startswith(b"\xab\xcd\x01"):
            key = b"Jk8qzuePiJ1qE3mDYhLQ3T73DtDoAhLP"
            seed = raw[3]
            data = json.loads(bytes((byte + seed - key[index % len(key)]) & 0xFF
                for index, byte in enumerate(raw[4:])).decode("utf-8"))
        else:
            data = response.json()
        url = safeextractfromdict(data, ["data", "url"], "") or (
            f"https://app.pd.nf.migu.cn/MIGUM3.0/v1.0/content/sub/listenSong.do?channel=mx"
            f"&copyrightId={song['copyrightId']}&contentId={song['contentId']}&toneFlag={fmt}"
            f"&resourceType={resource}&userId=15548614588710179085069&netType=00")
        log("migu", fmt, "OK", url)
        probe("migu", fmt, url, headers)


def kugou():
    guid = str(uuid.uuid4())
    cookies = {"KUGOU_API_GUID": guid,
               "KUGOU_API_MID": str(int(hashlib.md5(guid.encode()).hexdigest(), 16)),
               "KUGOU_API_DEV": "".join(random.choice("1234567890ABCDEFGHIJKLMNOPQRSTUVWXYZ") for _ in range(16)),
               "KUGOU_API_MAC": "".join(random.choice("1234567890ABCDEFGHIJKLMNOPQRSTUVWXYZ") for _ in range(12))}
    response = get("https://songsearch.kugou.com/song_search_v2",
                   params={"keyword": QUERY, "page": 1, "pagesize": 5})
    rows = [row for row in safeextractfromdict(response.json(), ["data", "lists"], [])
            if row.get("FileHash") and row.get("FailProcess", 0) == 0]
    if not rows:
        log("kugou", "search", "EMPTY", response.text[:180])
        return
    row = rows[0]
    print(f"## Kugou hash={row['FileHash']} title={row.get('SongName')} pay={row.get('PayType')}")
    session = requests.Session()
    try:
        kugou_utils.KugouMusicClientUtils.registerdevice(session, cookies)
    except Exception as error:
        print(f"## Kugou register device failed: {type(error).__name__}: {error}")
    for quality in ["viper_tape", "viper_clear", "viper_atmos", "flac", "high", "320", "128"]:
        try:
            data = kugou_utils.KugouMusicClientUtils.getsongurl(
                session, hash_value=row["FileHash"], album_id=int(row.get("AlbumID") or 0),
                album_audio_id=int(row.get("Audioid") or 0), quality=quality, cookies=dict(cookies))
            free_part = quality == "128"
            data = kugou_utils.KugouMusicClientUtils.getsongurl(
                session, hash_value=row["FileHash"], album_id=int(row.get("AlbumID") or 0),
                album_audio_id=int(row.get("Audioid") or 0), quality=quality,
                free_part=free_part, cookies=dict(cookies))
            url = data.get("url") or data.get("backupUrl")
            if isinstance(url, (list, tuple)):
                url = url[0] if url else ""
            if not url:
                log("kugou", quality, "NO_URL", json.dumps(data, ensure_ascii=False))
                continue
            log("kugou", quality, "OK", url)
            probe("kugou", quality, url)
        except Exception as error:
            log("kugou", quality, "ERROR", f"{type(error).__name__}: {error}")


def fivesing():
    response = get("http://search.5sing.kugou.com/home/json",
                   params={"keyword": QUERY, "sort": 1, "page": 1, "filter": 0, "type": 0},
                   headers={"Referer": "https://5sing.kugou.com/"})
    rows = [row for row in safeextractfromdict(response.json(), ["list"], [])
            if row.get("songId") and row.get("typeEname")]
    if not rows:
        log("5sing", "search", "EMPTY", response.text[:180])
        return
    row = rows[0]
    print(f"## 5SING id={row['songId']} title={row.get('songName')} type={row['typeEname']}")
    response = get("http://mobileapi.5sing.kugou.com/song/getSongUrl",
                   params={"songid": str(row["songId"]), "songtype": row["typeEname"]},
                   headers={"Referer": "https://5sing.kugou.com/"})
    data = json.loads(response.content.decode("utf-8", errors="replace"))
    for quality in ["sq", "hq", "lq"]:
        url = (safeextractfromdict(data, ["data", f"{quality}url"], "") or
               safeextractfromdict(data, ["data", f"{quality}url_backup"], ""))
        probe("5sing", quality, url)


if __name__ == "__main__":
    print(f"query={QUERY!r} upstream={UPSTREAM}")
    for runner in (netease, kuwo, migu, kugou, fivesing):
        try:
            runner()
        except Exception as error:
            print(f"## RUNNER FAILED {runner.__name__}: {type(error).__name__}: {error}", flush=True)
