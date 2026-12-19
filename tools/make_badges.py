#!/usr/bin/env python3
"""Rebuild the README's 3D push-button badges in docs/images/.

Same generator as harshbachun/harshbachun (tools/make_badges.py), with Mizu's buttons.
The release badge is static: update its value here on each release.

Style: a shields.io-like two-half badge (grey label | coloured value) on a
darker base, so the face looks like a raised key. Based on the Uiverse button
by Voxybuns (uiverse.io/Voxybuns/lucky-fireant-71). Each SVG loops a
rest -> lift -> press animation by itself, because GitHub renders README SVGs
as plain <img> that cannot react to the mouse.

Needs:
  - Python 3 with fontTools  (pip install fonttools)
  - Google Chrome / Chromium  (to measure the Verdana labels; set CHROME=...)
  - JetBrains Mono installed   (Bold static TTF, or the variable TTF; set JBM_TTF=...)
  - Verdana installed, so the label widths match what most viewers see

Run:  python tools/make_badges.py
The GitHub app caches README images by URL. If it keeps showing an old
button, bump the ?v=N on its link in README.md; if that is not enough,
give the file a new name.
Regenerating changes only the embedded font bytes (a font timestamp) when
nothing else changed: don't commit badges whose only diff is that.
"""

import base64
import glob
import html
import io
import json
import os
import shutil
import subprocess
import tempfile
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "docs" / "images"

# ---------------------------------------------------------------- buttons ---
# Order = README order; the loop animation takes turns left to right.
BUTTONS = [
    # file,              label,      value,              left,      colour,    base,      size,    icon
    ("badge-release",    "Release",  "v3.0.3",           "#555",    "#2f86c8", "#12344f", "small", "github"),
    ("badge-android",    "Android",  "11+",              "#555",    "#1f9d55", "#0f4a2a", "small", "android"),
    ("badge-kotlin",     "Kotlin",   ".kt",              "#555",    "#7f52ff", "#3b2577", "small", "kotlin"),
    ("badge-licence",    "Licence",  "MIT",              "#555",    "#3da639", "#1a4d1a", "small", "law"),
    ("download-button",  "",         "Download APK",     "#073042", "#1f9d55", "#0f4a2a", "large", "android"),
]
STAGGER = 0.3  # seconds between buttons

# font px, face height, inner padding, outer padding
SIZES = {"small": (13, 30, 9, 13), "large": (15, 44, 14, 18)}
RADIUS = 10.5
LABEL_FONT = 'Verdana, Geneva, "DejaVu Sans", sans-serif'

# 24x24 filled icons in their brand colours, as (fill, path) layers drawn in order.
#  github, android, kotlin, osi (Open Source Initiative): Simple Icons v9 (CC0 1.0).
#  Kotlin's logo is a gradient; it is drawn flat in Kotlin purple.
# Brand logos are trademarks of their owners.
ICONS = {
    "github": [("#fff", "M12 .297c-6.63 0-12 5.373-12 12 0 5.303 3.438 9.8 8.205 11.385.6.113.82-.258.82-.577 0-.285-.01-1.04-.015-2.04-3.338.724-4.042-1.61-4.042-1.61C4.422 18.07 3.633 17.7 3.633 17.7c-1.087-.744.084-.729.084-.729 1.205.084 1.838 1.236 1.838 1.236 1.07 1.835 2.809 1.305 3.495.998.108-.776.417-1.305.76-1.605-2.665-.3-5.466-1.332-5.466-5.93 0-1.31.465-2.38 1.235-3.22-.135-.303-.54-1.523.105-3.176 0 0 1.005-.322 3.3 1.23.96-.267 1.98-.399 3-.405 1.02.006 2.04.138 3 .405 2.28-1.552 3.285-1.23 3.285-1.23.645 1.653.24 2.873.12 3.176.765.84 1.23 1.91 1.23 3.22 0 4.61-2.805 5.625-5.475 5.92.42.36.81 1.096.81 2.22 0 1.606-.015 2.896-.015 3.286 0 .315.21.69.825.57C20.565 22.092 24 17.592 24 12.297c0-6.627-5.373-12-12-12")],
    "android": [("#3ddc84", "M17.523 15.3414c-.5511 0-.9993-.4486-.9993-.9997s.4483-.9993.9993-.9993c.5511 0 .9993.4483.9993.9993.0001.5511-.4482.9997-.9993.9997m-11.046 0c-.5511 0-.9993-.4486-.9993-.9997s.4482-.9993.9993-.9993c.5511 0 .9993.4483.9993.9993 0 .5511-.4483.9997-.9993.9997m11.4045-6.02l1.9973-3.4592a.416.416 0 00-.1521-.5676.416.416 0 00-.5676.1521l-2.0223 3.503C15.5902 8.2439 13.8533 7.8508 12 7.8508s-3.5902.3931-5.1367 1.0989L4.841 5.4467a.4161.4161 0 00-.5677-.1521.4157.4157 0 00-.1521.5676l1.9973 3.4592C2.6889 11.1867.3432 14.6589 0 18.761h24c-.3435-4.1021-2.6892-7.5743-6.1185-9.4396")],
    "kotlin": [("#7f52ff", "M24 24H0V0h24L12 12Z")],
    "osi": [("#3da639", "M11.959.447A11.938 11.938 0 000 12.407c0 5.576 3.874 10.097 7.783 11.114.193.05.392-.05.467-.234l2.771-6.822a.396.396 0 00-.246-.528C9.365 15.47 8.53 14.32 8.48 12.4c-.024-1.828 1.5-3.45 3.561-3.447 1.931.003 3.479 1.632 3.479 3.453 0 .966-.203 1.687-.575 2.238-.371.552-.922.951-1.695 1.239a.396.396 0 00-.23.515l2.685 6.903a.396.396 0 00.465.24C20.163 22.534 24 18.062 24 12.406 24 5.804 18.603.447 11.959.447z")],
    # GitHub's licence icon (Octicons law-16, MIT): the scales on a repo's licence tab. 16x16.
    "law": [("#fff", "M8.75.75V2h.985c.304 0 .603.08.867.231l1.29.736c.038.022.08.033.124.033h2.234a.75.75 0 0 1 0 1.5h-.427l2.111 4.692a.75.75 0 0 1-.154.838l-.53-.53.529.531-.001.002-.002.002-.006.006-.006.005-.01.01-.045.04c-.21.176-.441.327-.686.45C14.556 10.78 13.88 11 13 11a4.498 4.498 0 0 1-2.023-.454 3.544 3.544 0 0 1-.686-.45l-.045-.04-.016-.015-.006-.006-.004-.004v-.001a.75.75 0 0 1-.154-.838L12.178 4.5h-.162c-.305 0-.604-.079-.868-.231l-1.29-.736a.245.245 0 0 0-.124-.033H8.75V13h2.5a.75.75 0 0 1 0 1.5h-6.5a.75.75 0 0 1 0-1.5h2.5V3.5h-.984a.245.245 0 0 0-.124.033l-1.289.737c-.265.15-.564.23-.869.23h-.162l2.112 4.692a.75.75 0 0 1-.154.838l-.53-.53.529.531-.001.002-.002.002-.006.006-.016.015-.045.04c-.21.176-.441.327-.686.45C4.556 10.78 3.88 11 3 11a4.498 4.498 0 0 1-2.023-.454 3.544 3.544 0 0 1-.686-.45l-.045-.04-.016-.015-.006-.006-.004-.004v-.001a.75.75 0 0 1-.154-.838L2.178 4.5H1.75a.75.75 0 0 1 0-1.5h2.234a.249.249 0 0 0 .125-.033l1.288-.737c.265-.15.564-.23.869-.23h.984V.75a.75.75 0 0 1 1.5 0Zm2.945 8.477c.285.135.718.273 1.305.273s1.02-.138 1.305-.273L13 6.327Zm-10 0c.285.135.718.273 1.305.273s1.02-.138 1.305-.273L3 6.327Z")],
}

ICON_BOX = {"law": 16}  # default 24
ICON_W = {}  # width / height, for icons that are not square
ICON_H = {}  # px height overrides
ICON_TALL = set()  # drawn face - 14 tall (logos with fine detail), not font + 5


def find_chrome():
    for c in [os.environ.get("CHROME"), "google-chrome", "chromium", "chromium-browser", "chrome",
              "/opt/pw-browsers/chromium/chrome-linux64/chrome",
              r"C:\Program Files\Google\Chrome\Application\chrome.exe"]:
        if c and (shutil.which(c) or Path(c).is_file()):
            return shutil.which(c) or c
    for c in glob.glob("/opt/pw-browsers/chromium-*/chrome-linux64/chrome"):
        return c
    raise SystemExit("Chrome not found: set CHROME=/path/to/chrome")


def find_jbm():
    if os.environ.get("JBM_TTF"):
        return os.environ["JBM_TTF"]
    pats = ["/usr/share/fonts/**/JetBrainsMono-Bold.ttf", "/usr/share/fonts/**/JetBrainsMono*wght*.ttf",
            os.path.expanduser("~/.fonts/**/JetBrainsMono*.ttf"),
            os.path.expanduser("~/.local/share/fonts/**/JetBrainsMono*.ttf"),
            os.path.expanduser(r"~\AppData\Local\Microsoft\Windows\Fonts\JetBrainsMono*.ttf"),
            r"C:\Windows\Fonts\JetBrainsMono*.ttf"]
    for p in pats:
        hits = sorted(h for h in glob.glob(p, recursive=True) if "Italic" not in h)
        bold = [h for h in hits if h.endswith("-Bold.ttf")] or [h for h in hits if "wght" in h]
        if bold:
            return bold[0]
    raise SystemExit("JetBrains Mono not found: set JBM_TTF=/path/to/JetBrainsMono-Bold.ttf")


def measure_labels(labels, px_by_label):
    """Widths of Verdana bold labels, measured in headless Chrome."""
    texts = "".join(
        f'<text id="t{i}" style="font-family: {html.escape(LABEL_FONT)}; font-weight: bold; '
        f'font-size: {px_by_label[i]}px">{html.escape(t)}</text>'
        for i, t in enumerate(labels))
    page = f"""<!doctype html><html><body><svg xmlns="http://www.w3.org/2000/svg">{texts}</svg>
<pre id="out"></pre><script>
document.fonts.ready.then(() => {{
  const r = [...document.querySelectorAll('text')].map(t => t.getComputedTextLength());
  document.getElementById('out').textContent = 'W=' + JSON.stringify(r) + '=W';
}});</script></body></html>"""
    with tempfile.TemporaryDirectory() as d:
        f = Path(d, "m.html")
        f.write_text(page, encoding="utf-8")
        out = subprocess.run([find_chrome(), "--headless", "--no-sandbox", "--disable-gpu",
                              "--virtual-time-budget=2000", "--dump-dom", f.as_uri()],
                             capture_output=True, text=True, check=True).stdout
    return json.loads(out.split("W=", 1)[1].split("=W", 1)[0])


def font_data_uri(ttf_path, text):
    font = TTFont(ttf_path)
    if "fvar" in font:
        from fontTools.varLib import instancer
        font = instancer.instantiateVariableFont(font, {"wght": 700})
    opts = subset.Options(flavor="woff", name_IDs=["*"])
    sub = subset.Subsetter(opts)
    sub.populate(text=text)
    sub.subset(font)
    buf = io.BytesIO()
    font.flavor = "woff"
    font.save(buf)
    return "data:font/woff;base64," + base64.b64encode(buf.getvalue()).decode()


def n(x):
    return f"{x:.2f}".rstrip("0").rstrip(".")


def build(btn, label_w, delay, jbm):
    file, label, value, left, colour, base, size, icon = btn
    font, face_h, inner, outer = SIZES[size]
    rest, hover = 0.2 * font, 0.33 * font
    # icon is font+5 high, then a 5px gap before the label (none when there is no label)
    icon_h = (ICON_H.get(icon) or (face_h - 14 if icon in ICON_TALL else font + 5)) if icon else 0
    icon_dw = icon_h * ICON_W.get(icon, 1)
    icon_w = (icon_dw + 5 if label else icon_dw) if icon else 0
    label_w = label_w if label else 0
    value_w = len(value) * 0.6 * font
    a = round(outer + icon_w + label_w + inner)
    b = round(inner + value_w + outer)
    y = round(hover) + 2
    h = y + face_h + 1
    w = a + b + 2
    base_y = y + face_h / 2 + font * 0.36
    label_cx = 1 + outer + icon_w + label_w / 2
    value_cx = 1 + a + b / 2
    title = f"{label} {value}" if label else value
    label_svg = (f'\n    <text class="l" x="{n(label_cx)}" y="{n(base_y)}" text-anchor="middle">{html.escape(label)}</text>'
                 if label else "")

    icon_svg = ""
    if icon:
        s = icon_h / ICON_BOX.get(icon, 24)
        ix = 1 + outer
        iy = y + (face_h - icon_h) / 2
        icon_svg = "".join(
            f'\n    <path transform="translate({n(ix)} {n(iy)}) scale({n(s)})" fill="{fill}" d="{d}"/>'
            for fill, d in ICONS[icon])

    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}" role="img" aria-label="{html.escape(title)}">
  <title>{html.escape(title)}</title>
  <style>
    /* JetBrains Mono Bold, subset. SIL Open Font License 1.1, (c) The JetBrains Mono Project Authors. */
    @font-face {{ font-family: "JBM"; font-weight: 700; src: url({font_data_uri(jbm, value)}) format("woff"); }}
    .top {{ transform: translateY(-{n(rest)}px); transition: transform 160ms cubic-bezier(0.23, 1, 0.32, 1);
           animation: press 5s ease-in-out {n(delay)}s infinite; }}
    @keyframes press {{ 0%, 72% {{ transform: translateY(-{n(rest)}px); }} 80%, 86% {{ transform: translateY(-{n(hover)}px); }}
                       89% {{ transform: translateY(0); }} 94%, 100% {{ transform: translateY(-{n(rest)}px); }} }}
    @media (prefers-reduced-motion: reduce) {{ .top {{ animation: none; }} }}
    /* hover on the button shape, not svg:hover: opened on its own, the root svg
       matches :hover anywhere in the window.
       Press: 160ms strong ease-out (Emil Kowalski's design-eng rules: press feedback
       100-160ms, never ease-in on UI). */
    /* hover only on real pointers: touch screens fire a sticky hover on tap */
    @media (hover: hover) and (pointer: fine) {{
      .btn:hover .top {{ animation: none; transform: translateY(-{n(hover)}px); }} }}
    .btn:active .top {{ animation: none; transform: translateY(0); }}
    .btn {{ cursor: pointer; }}
    text {{ font-size: {font}px; font-weight: bold; fill: #fff; }}
    .l {{ font-family: {LABEL_FONT}; }}
    .v {{ font-family: "JBM", "JetBrains Mono", Consolas, monospace; }}
  </style>
  <defs><clipPath id="face"><rect x="1" y="{y}" width="{w - 2}" height="{face_h}" rx="{RADIUS}"/></clipPath></defs>
  <g class="btn">
  <rect x="1" y="{y}" width="{w - 2}" height="{face_h}" rx="{RADIUS}" fill="{base}"/>
  <g class="top">
    <g clip-path="url(#face)">
      <rect x="1" y="{y}" width="{a}" height="{face_h}" fill="{left}"/>
      <rect x="{1 + a}" y="{y}" width="{b}" height="{face_h}" fill="{colour}"/>
    </g>
    <rect x="2" y="{y + 1}" width="{w - 4}" height="{face_h - 2}" rx="{RADIUS - 1}" fill="none" stroke="{base}" stroke-width="2"/>{icon_svg}{label_svg}
    <text class="v" x="{n(value_cx)}" y="{n(base_y)}" text-anchor="middle" textLength="{n(value_w)}">{html.escape(value)}</text>
  </g>
  </g>
</svg>
"""


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    jbm = find_jbm()
    widths = measure_labels([b[1] or "x" for b in BUTTONS], [SIZES[b[6]][0] for b in BUTTONS])
    for i, (btn, lw) in enumerate(zip(BUTTONS, widths)):
        svg = build(btn, lw, i * STAGGER, jbm)
        (OUT / f"{btn[0]}.svg").write_text(svg, encoding="utf-8", newline="\n")
        print(f"{btn[0]}.svg  label {lw:.1f}px")


if __name__ == "__main__":
    main()
