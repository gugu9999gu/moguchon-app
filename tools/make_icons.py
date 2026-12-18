"""branding/icons/<key>.png (1024x1024) -> Android / iOS / 관리자 미리보기 아이콘 생성.

아이콘을 추가·교체하면 이 스크립트를 다시 돌리고 앱을 새로 빌드해야 한다
(홈 화면 아이콘은 앱 안에 들어 있는 것 중에서만 바꿀 수 있다).

    python -I tools/make_icons.py            # 생성
    python -I tools/make_icons.py --samples  # 기본 아이콘으로 샘플(xmas/newyear) 원본도 다시 만듦
"""
import json
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
ICONS = json.loads((ROOT / "branding/icons.json").read_text(encoding="utf-8"))
SRC = ROOT / "branding/icons"
RES = ROOT / "android/app/src/main/res"
XCASSETS = ROOT / "ios/App/Assets.xcassets"
PREVIEW = ROOT / "server/public/icons"

DENSITY = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
FG_SCALE = 0.80  # 적응형 아이콘에서 원본이 차지하는 비율 (안전 영역 66dp 안에 로고가 들어오게)
SAMPLE_COLORS = {"xmas": (198, 40, 40), "newyear": (21, 101, 192)}


def load(key):
    im = Image.open(SRC / f"{key}.png").convert("RGB")
    if im.size != (1024, 1024):
        im = im.resize((1024, 1024), Image.LANCZOS)
    return im


def make_samples():
    """기본 아이콘의 흰 배경만 색으로 바꾼 시험용 원본. 실제 출시 전에는 디자인 파일로 교체."""
    base = load("default")
    mask = Image.new("L", base.size, 0)
    rgba = base.convert("RGBA")
    # 모서리에서부터 흰 배경을 채워 투명 처리 (로고 안쪽 흰색은 유지)
    work = base.copy()
    for corner in [(0, 0), (1023, 0), (0, 1023), (1023, 1023)]:
        ImageDraw.floodfill(work, corner, (255, 0, 255), thresh=30)
    px, mp = work.load(), mask.load()
    for y in range(1024):
        for x in range(1024):
            if px[x, y] != (255, 0, 255):
                mp[x, y] = 255
    rgba.putalpha(mask)
    for key, color in SAMPLE_COLORS.items():
        out = Image.new("RGB", (1024, 1024), color)
        out.paste(rgba, (0, 0), rgba)
        out.save(SRC / f"{key}.png")


def android(key, im):
    bg = im.getpixel((0, 0))
    for name, d in DENSITY.items():
        folder = RES / f"mipmap-{name}"
        folder.mkdir(parents=True, exist_ok=True)
        im.resize((round(48 * d),) * 2, Image.LANCZOS).save(folder / f"ic_launcher_{key}.png")
        canvas = round(108 * d)
        fg = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
        inner = round(canvas * FG_SCALE)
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


def main():
    if "--samples" in sys.argv:
        make_samples()
    colors = []
    PREVIEW.mkdir(parents=True, exist_ok=True)
    for icon in ICONS:
        key = icon["key"]
        im = load(key)
        colors.append(android(key, im))
        ios(key, im)
        im.resize((192, 192), Image.LANCZOS).save(PREVIEW / f"{key}.png")
    (RES / "values").mkdir(parents=True, exist_ok=True)
    (RES / "values/icon_colors.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n' + "".join(colors) + "</resources>\n", encoding="utf-8"
    )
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
    print("icons:", ", ".join(i["key"] for i in ICONS))


if __name__ == "__main__":
    main()
