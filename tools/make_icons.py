"""branding/icons/<key>.png (1024x1024) -> Android / iOS / 관리자 미리보기 아이콘 생성.

아이콘을 추가·교체하면 이 스크립트를 다시 돌리고 앱을 새로 빌드해야 한다
(홈 화면 아이콘은 앱 안에 들어 있는 것 중에서만 바꿀 수 있다).
Android 런처 alias 와 iOS 대체 아이콘 목록도 이 스크립트가 icons.json 에 맞춰 고쳐 쓴다.

    python -I tools/make_icons.py          # 생성
    python -I tools/make_icons.py --pull   # 관리 화면에서 올린 아이콘을 먼저 내려받아 branding/ 에 추가한 뒤 생성
                                           # (secrets/app-proxy.env 의 APP_API_ORIGIN, APP_PROXY_SECRET 사용)
"""
import io
import json
import re
import shutil
import sys
import urllib.request
from pathlib import Path

from PIL import Image, ImageChops

ROOT = Path(__file__).resolve().parent.parent
ICONS_JSON = ROOT / "branding/icons.json"
SRC = ROOT / "branding/icons"
RES = ROOT / "android/app/src/main/res"
MANIFEST = ROOT / "android/app/src/main/AndroidManifest.xml"
PROJECT_YML = ROOT / "ios/project.yml"
XCASSETS = ROOT / "ios/App/Assets.xcassets"
PREVIEW = ROOT / "server/public/icons"

DENSITY = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
FG_SCALE = 0.80  # 적응형 아이콘에서 기본 로고 원본이 차지하는 비율 (안전 영역 66dp 안에 로고가 들어오게)
KEY = re.compile(r"^[a-z][a-z0-9]{1,19}$")  # server/src/logic.js 의 ICON_KEY 와 같다


def load(key):
    im = Image.open(SRC / f"{key}.png").convert("RGB")
    if im.size != (1024, 1024):
        im = im.resize((1024, 1024), Image.LANCZOS)
    return im


def fetch(url, headers=None):
    req = urllib.request.Request(url, headers={"User-Agent": "moguchon-make-icons", **(headers or {})})
    with urllib.request.urlopen(req, timeout=30) as res:
        return res.read()


def pull(icons):
    """관리 화면에서 올린(아직 앱에 없는) 아이콘을 branding/ 에 추가한다."""
    env = dict(
        line.split("=", 1)
        for line in (ROOT / "secrets/app-proxy.env").read_text(encoding="utf-8").splitlines()
        if "=" in line and not line.startswith("#")
    )
    origin = env["APP_API_ORIGIN"].strip().rstrip("/")
    body = json.loads(fetch(f"{origin}/admin/api/state", {"x-proxy-secret": env["APP_PROXY_SECRET"].strip()}))
    have = {i["key"] for i in icons}
    for up in body["state"].get("icons", []):
        if up["key"] in have or not KEY.match(up["key"]):
            continue
        im = Image.open(io.BytesIO(fetch(body["imageBase"] + up["img"]))).convert("RGB")
        im.resize((1024, 1024), Image.LANCZOS).save(SRC / f"{up['key']}.png", optimize=True)
        icons.append({"key": up["key"], "label": up["label"]})
        print("pulled:", up["key"], up["label"])
    ICONS_JSON.write_text(
        "[\n" + ",\n".join(f"  {json.dumps(i, ensure_ascii=False)}" for i in icons) + "\n]\n", encoding="utf-8"
    )


def fg_scale(key, im):
    """그림이 기본 로고보다 꽉 찬 아이콘은 런처가 보여 주는 원(108dp 중 지름 72dp) 안에 다 들어오게 더 줄인다."""
    if key == "default":
        return FG_SCALE
    n = 256
    diff = ImageChops.difference(im, Image.new("RGB", im.size, im.getpixel((0, 0)))).convert("L")
    px = diff.point(lambda v: 255 * (v > 24)).resize((n, n), Image.BOX).load()
    far = max((((x + 0.5) / n - 0.5) ** 2 + ((y + 0.5) / n - 0.5) ** 2) ** 0.5 for x in range(n) for y in range(n) if px[x, y] > 64)
    # 모서리까지 그림이 찬 아이콘은 줄이면 테두리가 생기므로 그대로 둔다
    return FG_SCALE if far > 0.65 else min(FG_SCALE, 36 / 108 / far)


def android(key, im):
    bg = im.getpixel((0, 0))
    scale = fg_scale(key, im)
    print(f"{key}: Android 전경 비율 {scale:.2f}")
    for name, d in DENSITY.items():
        folder = RES / f"mipmap-{name}"
        folder.mkdir(parents=True, exist_ok=True)
        im.resize((round(48 * d),) * 2, Image.LANCZOS).save(folder / f"ic_launcher_{key}.png")
        canvas = round(108 * d)
        fg = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
        inner = round(canvas * scale)
        fg.paste(im.resize((inner, inner), Image.LANCZOS), ((canvas - inner) // 2,) * 2)
        fg.save(folder / f"ic_launcher_{key}_fg.png")
    v26 = RES / "mipmap-anydpi-v26"
    v26.mkdir(parents=True, exist_ok=True)
    (v26 / f"ic_launcher_{key}.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        f'    <background android:drawable="@color/ic_launcher_{key}_bg" />\n'
        f'    <foreground android:drawable="@mipmap/ic_launcher_{key}_fg" />\n'
        "</adaptive-icon>\n",
        encoding="utf-8",
    )
    return f'    <color name="ic_launcher_{key}_bg">#{bg[0]:02X}{bg[1]:02X}{bg[2]:02X}</color>\n'


ALIAS = """        <activity-alias
            android:name=".Icon_{k}"
            android:enabled="false"
            android:exported="true"
            android:icon="@mipmap/ic_launcher_{k}"
            android:targetActivity=".MainActivity">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity-alias>
"""


def android_aliases(keys):
    """매니페스트의 icons:start ~ icons:end 사이를 기본 외 아이콘의 launcher alias 로 채운다."""
    start, end = "<!-- icons:start", "<!-- icons:end -->"
    head, rest = MANIFEST.read_text(encoding="utf-8").split(start, 1)
    old, tail = rest.split(end, 1)
    comment = old.split("\n", 1)[0]  # 시작 표시 줄의 나머지(설명)는 그대로 둔다
    body = "".join(ALIAS.format(k=k) for k in keys if k != "default")
    MANIFEST.write_text(f"{head}{start}{comment}\n{body}        {end}{tail}", encoding="utf-8")


def ios(key, im):
    name = "AppIcon" if key == "default" else f"AppIcon-{key}"
    folder = XCASSETS / f"{name}.appiconset"
    folder.mkdir(parents=True, exist_ok=True)
    im.save(folder / "icon-1024.png")  # RGB (App Store 아이콘은 알파 채널 금지)
    (folder / "Contents.json").write_text(
        json.dumps(
            {
                "images": [{"filename": "icon-1024.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"}],
                "info": {"author": "xcode", "version": 1},
            },
            indent=2,
        ),
        encoding="utf-8",
    )


def remove_stale(keys):
    """icons.json 에서 빠진 아이콘의 생성물을 지운다."""
    for f in RES.glob("mipmap-*/ic_launcher_*"):
        if f.stem.removeprefix("ic_launcher_").removesuffix("_fg") not in keys:
            f.unlink()
    for d in XCASSETS.glob("AppIcon-*.appiconset"):
        if d.name.removeprefix("AppIcon-").removesuffix(".appiconset") not in keys:
            shutil.rmtree(d)
    for f in PREVIEW.glob("*.png"):
        if f.stem not in keys:
            f.unlink()


def main():
    icons = json.loads(ICONS_JSON.read_text(encoding="utf-8"))
    if "--pull" in sys.argv:
        pull(icons)
    keys = [i["key"] for i in icons]
    bad = [k for k in keys if not KEY.match(k)]
    if bad or keys[0] != "default" or len(set(keys)) != len(keys):
        sys.exit(f"icons.json: 첫 항목은 default, key 는 영소문자로 시작하는 영소문자·숫자 2~20자이고 겹치지 않아야 한다 {bad}")
    remove_stale(set(keys))
    colors = []
    PREVIEW.mkdir(parents=True, exist_ok=True)
    for key in keys:
        im = load(key)
        colors.append(android(key, im))
        ios(key, im)
        im.resize((192, 192), Image.LANCZOS).save(PREVIEW / f"{key}.png")
    (RES / "values").mkdir(parents=True, exist_ok=True)
    (RES / "values/icon_colors.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n' + "".join(colors) + "</resources>\n", encoding="utf-8"
    )
    android_aliases(keys)
    names = " ".join(f"AppIcon-{k}" for k in keys if k != "default")
    yml, n = re.subn(
        r"(ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES:).*", rf"\g<1> {names}", PROJECT_YML.read_text(encoding="utf-8")
    )
    if n != 1:
        sys.exit("ios/project.yml 에서 ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES 줄을 찾지 못했다")
    PROJECT_YML.write_text(yml, encoding="utf-8")
    XCASSETS.mkdir(parents=True, exist_ok=True)
    (XCASSETS / "Contents.json").write_text(json.dumps({"info": {"author": "xcode", "version": 1}}, indent=2), encoding="utf-8")
    # iOS 기본 스플래시 로고 (서버 스플래시 이미지가 없을 때)
    logo = XCASSETS / "SplashLogo.imageset"
    logo.mkdir(parents=True, exist_ok=True)
    load("default").resize((660, 660), Image.LANCZOS).save(logo / "logo.png")
    (logo / "Contents.json").write_text(
        json.dumps({"images": [{"filename": "logo.png", "idiom": "universal"}], "info": {"author": "xcode", "version": 1}}, indent=2),
        encoding="utf-8",
    )
    print("icons:", ", ".join(keys))


if __name__ == "__main__":
    main()
