#!/usr/bin/env python3
"""Draws the app icon: a Q with a voice in it.

Writes the Android vector drawables and the SVG sources of the store images.
"""
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res/drawable"
ART = ROOT / "design"

# Bars around the center of a 108x108 canvas: distance from the middle, height.
BARS = [(-11.6, 7), (-5.8, 17), (0, 25), (5.8, 13), (11.6, 7)]
WIDTH = 3.4
CURSOR = 44
RING, STROKE = 23, 5.6  # the letter Q around the bars


def rounded(x, y, w, h, r):
    return (f"M{x + r:.2f},{y:.2f}h{w - 2 * r:.2f}a{r:.2f},{r:.2f} 0 0 1 {r:.2f},{r:.2f}v{h - 2 * r:.2f}"
            f"a{r:.2f},{r:.2f} 0 0 1 -{r:.2f},{r:.2f}h-{w - 2 * r:.2f}a{r:.2f},{r:.2f} 0 0 1 -{r:.2f},-{r:.2f}"
            f"v-{h - 2 * r:.2f}a{r:.2f},{r:.2f} 0 0 1 {r:.2f},-{r:.2f}z")


def bars(cx=54, cy=54, scale=1.0):
    w = WIDTH * scale
    return "".join(rounded(cx + dx * scale - w / 2, cy - h * scale / 2, w, h * scale, w / 2 - 0.001) for dx, h in BARS)


def cursor(cx=54, cy=54, scale=1.0):
    """An I-beam: a stem with a serif at each end."""
    w, h, serif = WIDTH * scale, CURSOR * scale, 13 * scale
    stem = rounded(cx - w / 2, cy - h / 2, w, h, w / 2 - 0.001)
    top = rounded(cx - serif / 2, cy - h / 2, serif, w, w / 2 - 0.001)
    bottom = rounded(cx - serif / 2, cy + h / 2 - w, serif, w, w / 2 - 0.001)
    return stem + top + bottom


def ring(cx=54, cy=54, scale=1.0):
    """The Q as lines: a circle and its tail."""
    r = RING * scale
    near, far = 11.5 * scale, 21.5 * scale
    return (f"M{cx - r:.2f},{cy:.2f}a{r:.2f},{r:.2f} 0 1 1 {2 * r:.2f},0a{r:.2f},{r:.2f} 0 1 1 -{2 * r:.2f},0z"
            f"M{cx + near:.2f},{cy + near:.2f}L{cx + far:.2f},{cy + far:.2f}")


def vector(paths, line=None, width=108, height=108):
    """[paths] are filled; [line] is a color, a path and a thickness."""
    body = "".join(f'    <path android:fillColor="{color}" android:pathData="{data}" />\n' for color, data in paths)
    if line:
        color, data, thickness = line
        body += (f'    <path android:strokeColor="{color}" android:strokeWidth="{thickness:.2f}" android:strokeLineCap="round"\n'
                 f'        android:pathData="{data}" />\n')
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="{width}dp"\n    android:height="{height}dp"\n'
            f'    android:viewportWidth="{width}"\n    android:viewportHeight="{height}">\n{body}</vector>\n')


def drawing(cx, cy, scale):
    """The same for SVG."""
    return (f'<path fill="{LIGHT}" d="{bars(cx, cy, scale)}"/>'
            f'<path fill="none" stroke="{WHITE}" stroke-width="{STROKE * scale:.2f}" stroke-linecap="round" d="{ring(cx, cy, scale)}"/>')


BACKGROUND = "#2A2F7A"
LIGHT = "#8FE3FF"
WHITE = "#FFFFFF"

if __name__ == "__main__":
    ART.mkdir(exist_ok=True)
    (RES / "ic_launcher_background.xml").write_text(vector([(BACKGROUND, "M0,0h108v108h-108z")]))
    (RES / "ic_launcher_foreground.xml").write_text(vector([(LIGHT, bars())], (WHITE, ring(), STROKE)))
    (RES / "ic_launcher_monochrome.xml").write_text(vector([(WHITE, bars())], (WHITE, ring(), STROKE)))
    (RES / "tv_banner.xml").write_text(vector(
        [(BACKGROUND, "M0,0h320v180h-320z"), (LIGHT, bars(160, 90, 2.4))], (WHITE, ring(160, 90, 2.4), STROKE * 2.4), 320, 180))
    # Google Play rounds the corners itself.
    (ART / "icon.svg").write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><rect width="512" height="512" fill="{BACKGROUND}"/>'
        f'{drawing(256, 256, 512 / 72)}</svg>\n')
