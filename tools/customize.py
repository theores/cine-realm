"""Prepare branding in a disposable checkout. Only validated values enter Gradle."""
import base64
import hashlib
import io
import json
import os
import re
from pathlib import Path
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app/src/main/res"
OFFICIAL = "theores/cine-realm"


def check(ok, field):
    if not ok:
        raise ValueError("Invalid " + field)


def address(value, site):
    check(isinstance(value, str) and len(value) <= 2048, "address")
    if not value:
        return ""
    parsed = urlsplit(value)
    check(parsed.scheme in ("https", "http") and parsed.hostname and parsed.hostname.isascii()
          and re.fullmatch(r"[A-Za-z0-9.:-]+", parsed.hostname) and parsed.username is None
          and not parsed.fragment and (not site or not parsed.query)
          and not re.search(r'[\s"\\\x00-\x1f]', value) and parsed.port != 0, "address")
    return value.rstrip("/") if site else value


def configuration(data, repo):
    check(re.fullmatch(r"[\w.-]+/[\w.-]+", repo), "repository")
    name = data.get("name", "映界")
    check(re.fullmatch(r"[\w\u4e00-\u9fff][\w\u4e00-\u9fff .-]{0,23}", name), "name")
    suffix = hashlib.sha256(repo.lower().encode()).hexdigest()[:12]
    app_id = data.get("id") or "app.cinerealm.f" + suffix
    check(re.fullmatch(r"[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*){1,9}", app_id)
          and app_id != "com.cinerealm.app", "application ID")
    decoder = data.get("decoder", "AUTO")
    accent = data.get("accent", "#58B6FF")
    check(decoder in ("AUTO", "SYSTEM", "SOFTWARE"), "decoder")
    check(re.fullmatch("#[0-9A-Fa-f]{6}", accent), "accent")
    settings = dict(NAME=name, ID=app_id, SERVER=address(data.get("server", ""), True),
                    LIVE=address(data.get("live", ""), False), DECODER=decoder, ACCENT=accent, REPO=repo)
    for key, default in (("locked", False), ("autoplay", True), ("next", True)):
        value = data.get(key, default)
        check(type(value) is bool, key)
        settings[key.upper()] = str(value).lower()
    check(settings["LOCKED"] == "false" or settings["SERVER"], "server lock")
    return settings


def brand(data):
    from PIL import Image, ImageOps
    Image.MAX_IMAGE_PIXELS = 4_000_000

    def picture(key, size):
        raw = base64.b64decode(data[key], validate=True)
        im = Image.open(io.BytesIO(raw), formats=["PNG", "JPEG", "WEBP"])
        check(im.width * im.height <= 4_000_000, key)
        return ImageOps.fit(im.convert("RGBA"), size, method=Image.Resampling.LANCZOS)

    banner = Image.new("RGBA", (320, 180), "#10131E")
    if data.get("icon"):
        logo = picture("icon", (384, 384))
        logo.save(RES / "drawable/brand_logo.webp", quality=94)
        logo.resize((96, 96)).save(RES / "drawable-mdpi/startup_logo.png")
        banner.alpha_composite(logo.resize((126, 126)), (97, 27))
    else:
        logo = Image.open(RES / "drawable/brand_logo.webp").convert("RGBA")
        banner.alpha_composite(logo.resize((126, 126)), (97, 27))
    if data.get("banner"):
        banner = picture("banner", (320, 180))
    banner.save(RES / "drawable-xhdpi/brand_tv_banner.png")


if __name__ == "__main__":
    repo = os.environ["GITHUB_REPOSITORY"]
    check(repo.lower() != OFFICIAL, "custom build repository")
    data = json.loads(os.environ.get("CUSTOM_CONFIG") or "{}")
    values = configuration(data, repo)
    brand(data)
    login = ROOT / "app/src/main/assets/remote/login.html"
    login.write_text(login.read_text(encoding="utf-8").replace("映界", values["NAME"]), encoding="utf-8")
    with open(os.environ["GITHUB_ENV"], "a", encoding="utf-8") as env:
        for key, value in values.items():
            print("CR_" + key + "=" + value, file=env)
