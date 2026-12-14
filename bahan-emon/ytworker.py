#!/usr/bin/env python3
# Worker YouTube Robot HP Emon. Dipanggil aplikasi:
#   python ytworker.py download <query-atau-url> <folder-keluaran>
#   python ytworker.py search <query>
#   python ytworker.py autoplay <judul-lagu-sekarang> <folder-keluaran>
# Keluaran: satu baris JSON di stdout. Log yt-dlp dibuang ke stderr.
import json
import os
import sys

BAHAN = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(BAHAN, "yt-dlp"))

import yt_dlp  # noqa: E402


def opsi_dasar():
    qjs = os.path.join(BAHAN, "bin", "qjs")
    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "socket_timeout": 30,
        "retries": 3,
        "fragment_retries": 3,
        "remote_components": ["ejs:github"],
        "js_runtimes": {"quickjs": {"path": qjs}},
        "extractor_args": {"youtube": {"player_client": ["android_vr", "web_safari", "mweb"]}},
    }
    cookies = os.environ.get("ROBOT_COOKIES", "")
    if cookies and os.path.exists(cookies):
        opts["cookiefile"] = cookies
    proxy = os.environ.get("ROBOT_PROXY", "")
    if proxy:
        opts["proxy"] = proxy
    return opts


def unduh(query, folder):
    os.makedirs(folder, exist_ok=True)
    opts = opsi_dasar()
    opts.update({
        "format": "bestaudio[ext=m4a]/bestaudio[acodec^=mp4a]/bestaudio/best",
        "outtmpl": os.path.join(folder, "%(id)s.%(ext)s"),
        "default_search": "ytsearch1",
        "restrictfilenames": True,
        "overwrites": True,
    })
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(query, download=True)
        if info is None:
            raise RuntimeError("Tidak ada hasil.")
        if "entries" in info:
            entries = [e for e in info["entries"] if e]
            if not entries:
                raise RuntimeError("Hasil pencarian kosong.")
            info = entries[0]
        berkas = None
        for dl in info.get("requested_downloads") or []:
            if dl.get("filepath") and os.path.exists(dl["filepath"]):
                berkas = dl["filepath"]
                break
        if not berkas:
            berkas = ydl.prepare_filename(info)
        if not os.path.exists(berkas):
            raise RuntimeError("File lagu tidak ditemukan sesudah unduh.")
        return {
            "ok": True,
            "title": info.get("title") or "Tanpa judul",
            "uploader": info.get("uploader") or "",
            "duration": info.get("duration") or 0,
            "file": berkas,
            "id": info.get("id") or "",
        }


def cari(query):
    opts = opsi_dasar()
    opts.update({"extract_flat": True, "default_search": "ytsearch5"})
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(query, download=False)
        hasil = []
        for e in (info or {}).get("entries") or []:
            if e:
                hasil.append({
                    "title": e.get("title") or "Tanpa judul",
                    "url": e.get("url") or ("https://www.youtube.com/watch?v=" + (e.get("id") or "")),
                    "duration": e.get("duration") or 0,
                })
        return {"ok": True, "results": hasil}


def main():
    try:
        perintah = sys.argv[1]
        if perintah == "download":
            print(json.dumps(unduh(sys.argv[2], sys.argv[3])))
        elif perintah == "search":
            print(json.dumps(cari(sys.argv[2])))
        elif perintah == "autoplay":
            judul = sys.argv[2]
            folder = sys.argv[3]
            # Lagu berikutnya: cari artis/judul mirip, hindari kata cover/reggae
            # kecuali judul aslinya memang mengandung kata itu.
            q = judul
            for kata in ("official", "audio", "video", "lyrics", "lirik"):
                q = q.replace(kata, "").replace(kata.title(), "")
            print(json.dumps(unduh("ytsearch1:" + q.strip() + " official audio", folder)))
        else:
            raise RuntimeError("Perintah tidak dikenal: " + perintah)
    except Exception as e:  # noqa: BLE001
        print(json.dumps({"ok": False, "error": str(e)[:500]}))


if __name__ == "__main__":
    main()
