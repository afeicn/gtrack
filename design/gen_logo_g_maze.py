#!/usr/bin/env python3
"""Generate a parametric circular-maze G mark and its comparison board.

The maze is a polar grid carved by randomized depth-first search. SVG walls are
the closed cell borders; omitted borders are passages. The outer ring has a
right-side opening, and a horizontal bar crosses that opening to make the G.
"""

from __future__ import annotations

import argparse
import html
import math
import random
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable


BASE_DIR = Path(__file__).resolve().parent
FOREST = "#4B8036"
LEAF = "#6DB342"
AMBER = "#F2B137"
INK = "#17201D"
PAPER = "#FFFFFF"
CX = CY = 54.0
OUTER_R = 31.0  # leaves the mark inside the 66x66 central safe area
INNER_R = 13.5
OPEN_ANGLE = 72.0
BAR_LENGTH = 28.0


@dataclass(frozen=True)
class Variant:
    slug: str
    title: str
    descriptor: str
    rings: int
    radial_walls: int
    entry_angle: float
    seed: int
    gap_angles: tuple[float, ...] = ()


def norm_angle(angle: float) -> float:
    return (angle + 180.0) % 360.0 - 180.0


def angle_delta(a: float, b: float) -> float:
    return abs(norm_angle(a - b))


def polar(r: float, angle: float) -> tuple[float, float]:
    rad = math.radians(angle)
    return CX + r * math.cos(rad), CY + r * math.sin(rad)


def fmt(value: float) -> str:
    return f"{value:.3f}".rstrip("0").rstrip(".")


def edge_key(a: tuple[int, int], b: tuple[int, int]) -> tuple[tuple[int, int], tuple[int, int]]:
    return (a, b) if a < b else (b, a)


class PolarMaze:
    def __init__(
        self,
        rings: int = 4,
        radial_walls: int = 18,
        entry_angle: float = -30.0,
        exit_angle: float = 0.0,
        gap_angles: Iterable[float] = (),
        seed: int = 27,
        outer_radius: float = OUTER_R,
        inner_radius: float = INNER_R,
        open_angle: float = OPEN_ANGLE,
        bar_length: float = BAR_LENGTH,
        stroke_width: float = 3.4,
        wall_width: float | None = None,
        accent_color: str = LEAF,
    ) -> None:
        if rings < 3:
            raise ValueError("--rings must be at least 3 for the requested maze depth")
        if radial_walls < 8:
            raise ValueError("--radial-walls must be at least 8")
        if inner_radius <= 0 or outer_radius <= inner_radius:
            raise ValueError("radius must satisfy 0 < inner < outer")
        if not 0 < open_angle < 150:
            raise ValueError("--open-angle must be between 0 and 150 degrees")
        if bar_length <= 0:
            raise ValueError("--bar-length must be positive")
        if stroke_width <= 0:
            raise ValueError("--stroke-width must be positive")
        if wall_width is not None and wall_width <= 0:
            raise ValueError("--wall-width must be positive")
        if angle_delta(entry_angle, 0.0) > open_angle / 2.0:
            raise ValueError("--entry-angle must sit within the right-side G opening")

        self.rings = rings
        self.sectors = radial_walls
        self.step = 360.0 / radial_walls
        self.entry_angle = norm_angle(entry_angle)
        self.exit_angle = norm_angle(exit_angle)
        self.entry_col = self.nearest_sector(entry_angle)
        self.exit_col = self.nearest_sector(exit_angle)
        self.outer_radius = outer_radius
        self.inner_radius = inner_radius
        self.open_angle = open_angle
        self.bar_length = min(bar_length, outer_radius)
        self.bar_start_radius = max(2.0, outer_radius - self.bar_length)
        self.stroke_width = stroke_width
        self.wall_width = wall_width
        self.accent_color = accent_color
        self.radii = [inner_radius + (outer_radius - inner_radius) * k / rings for k in range(rings + 1)]
        self.centers = [(self.radii[i] + self.radii[i + 1]) / 2.0 for i in range(rings)]
        self.passages: set[tuple[tuple[int, int], tuple[int, int]]] = set()
        self._carve(seed)
        self._add_gap_passages(gap_angles)
        self.start = (rings - 1, self.entry_col)
        self.goal = (0, self.exit_col)
        self.solution = self._solve()
        self.route_points = self._route_points()

    def nearest_sector(self, angle: float) -> int:
        return min(range(self.sectors), key=lambda c: angle_delta(self.sector_center(c), angle))

    def sector_center(self, col: int) -> float:
        # Center one sector on 0 degrees so the G crossbar and inner exit align.
        return norm_angle((col - self.sectors // 2) * self.step)

    def sector_bounds(self, col: int) -> tuple[float, float]:
        center = self.sector_center(col)
        return center - self.step / 2.0, center + self.step / 2.0

    def _neighbors(self, node: tuple[int, int]) -> list[tuple[int, int]]:
        row, col = node
        result = [
            (row, (col - 1) % self.sectors),
            (row, (col + 1) % self.sectors),
        ]
        if row > 0:
            result.append((row - 1, col))
        if row < self.rings - 1:
            result.append((row + 1, col))
        return result

    def _carve(self, seed: int) -> None:
        rng = random.Random(seed)
        root = (self.rings - 1, self.entry_col)
        visited = {root}
        stack = [root]
        while stack:
            current = stack[-1]
            options = [node for node in self._neighbors(current) if node not in visited]
            if not options:
                stack.pop()
                continue
            rng.shuffle(options)
            nxt = options[0]
            self.passages.add(edge_key(current, nxt))
            visited.add(nxt)
            stack.append(nxt)

    def _add_gap_passages(self, angles: Iterable[float]) -> None:
        for angle in angles:
            col = self.nearest_sector(angle)
            for row in range(self.rings - 1):
                self.passages.add(edge_key((row, col), (row + 1, col)))

    def _solve(self) -> list[tuple[int, int]]:
        pending = [self.start]
        previous: dict[tuple[int, int], tuple[int, int] | None] = {self.start: None}
        while pending:
            node = pending.pop(0)
            if node == self.goal:
                break
            for nxt in self._neighbors(node):
                if nxt in previous or edge_key(node, nxt) not in self.passages:
                    continue
                previous[nxt] = node
                pending.append(nxt)
        if self.goal not in previous:
            raise RuntimeError("maze has no path from entry to the G bar exit")
        route = []
        node: tuple[int, int] | None = self.goal
        while node is not None:
            route.append(node)
            node = previous[node]
        return list(reversed(route))

    def _route_points(self) -> list[tuple[float, float]]:
        start_row, start_col = self.start
        entry_center = self.sector_center(start_col)
        points = [polar(self.outer_radius, self.entry_angle)]
        entry_delta = norm_angle(entry_center - self.entry_angle)
        entry_steps = max(1, math.ceil(abs(entry_delta) / 3.0))
        for n in range(1, entry_steps + 1):
            points.append(polar(self.outer_radius, self.entry_angle + entry_delta * n / entry_steps))
        points.append(polar(self.centers[start_row], self.sector_center(start_col)))
        for (row_a, col_a), (row_b, col_b) in zip(self.solution, self.solution[1:]):
            if row_a == row_b:
                a0 = self.sector_center(col_a)
                a1 = self.sector_center(col_b)
                delta = norm_angle(a1 - a0)
                radius = self.centers[row_a]
                subdivisions = max(2, math.ceil(abs(delta) / 5.0))
                for n in range(1, subdivisions + 1):
                    points.append(polar(radius, a0 + delta * n / subdivisions))
            else:
                points.append(polar(self.centers[row_b], self.sector_center(col_b)))
        goal_row, goal_col = self.goal
        exit_angle = self.sector_center(goal_col)
        points.append(polar(self.inner_radius, exit_angle))
        # Leave the inner channel into the open center and connect to the G bar.
        cavity_r = max(1.0, self.inner_radius - 1.4)
        points.append(polar(cavity_r, exit_angle))
        points.append(polar(self.bar_start_radius, 0.0))
        return points

    def _arc_path(self, radius: float, col: int) -> str:
        a0, a1 = self.sector_bounds(col)
        return self._arc_path_between(radius, a0, a1)

    def _arc_path_between(self, radius: float, a0: float, a1: float) -> str:
        x0, y0 = polar(radius, a0)
        x1, y1 = polar(radius, a1)
        return f"M {fmt(x0)} {fmt(y0)} A {fmt(radius)} {fmt(radius)} 0 0 1 {fmt(x1)} {fmt(y1)}"

    def _radial_path(self, radius0: float, radius1: float, angle: float) -> str:
        x0, y0 = polar(radius0, angle)
        x1, y1 = polar(radius1, angle)
        return f"M {fmt(x0)} {fmt(y0)} L {fmt(x1)} {fmt(y1)}"

    def wall_markup(self, color: str = FOREST, line_width: float | None = None, wall_width: float | None = None) -> str:
        lane = min(self.radii[i + 1] - self.radii[i] for i in range(self.rings))
        line_width = line_width if line_width is not None else self.stroke_width
        fine = wall_width if wall_width is not None else self.wall_width
        fine = fine if fine is not None else min(1.9, max(1.15, lane * 0.35))
        pieces: list[str] = []
        # Concentric walls: outer rail is heavier for the first read as G.
        for boundary in range(self.rings + 1):
            radius = self.radii[boundary]
            for col in range(self.sectors):
                if boundary == 0:
                    if col == self.exit_col:
                        continue
                else:
                    if edge_key((boundary - 1, col), (boundary, col)) in self.passages:
                        continue
                width = line_width if boundary == self.rings else fine
                if boundary == self.rings:
                    # Trim the outer rail at the exact opening angle rather than
                    # dropping whole sectors; this keeps the G mouth clean.
                    a0, a1 = self.sector_bounds(col)
                    half = self.open_angle / 2.0
                    if a0 < -half:
                        end = min(a1, -half)
                        if end - a0 > 0.05:
                            pieces.append(f'<path d="{self._arc_path_between(radius, a0, end)}" stroke="{color}" stroke-width="{fmt(width)}"/>')
                    if a1 > half:
                        start = max(a0, half)
                        if a1 - start > 0.05:
                            pieces.append(f'<path d="{self._arc_path_between(radius, start, a1)}" stroke="{color}" stroke-width="{fmt(width)}"/>')
                else:
                    pieces.append(f'<path d="{self._arc_path(radius, col)}" stroke="{color}" stroke-width="{fmt(width)}"/>')

        # Short radial walls are the angular partitions of the polar maze.
        for row in range(self.rings):
            inner, outer = self.radii[row], self.radii[row + 1]
            for col in range(self.sectors):
                nxt = (col + 1) % self.sectors
                if edge_key((row, col), (row, nxt)) in self.passages:
                    continue
                angle = self.sector_center(col) + self.step / 2.0
                pieces.append(f'<path d="{self._radial_path(inner, outer, angle)}" stroke="{color}" stroke-width="{fmt(fine)}" stroke-linecap="butt"/>')

        bx0, by0 = polar(self.bar_start_radius, 0.0)
        bx1, by1 = polar(self.outer_radius, 0.0)
        pieces.append(
            f'<path d="M {fmt(bx0)} {fmt(by0)} L {fmt(bx1)} {fmt(by1)}" '
            f'stroke="{color}" stroke-width="{fmt(line_width)}" stroke-linecap="square"/>'
        )
        # A small leaf-green goal sits at the inner end of the G's crossbar.
        pieces.append(f'<circle cx="{fmt(bx0)}" cy="{fmt(by0)}" r="1.45" fill="{self.accent_color}"/>')
        return "\n".join(pieces)

    def route_path_d(self) -> str:
        if not self.route_points:
            return ""
        return "M " + " L ".join(f"{fmt(x)} {fmt(y)}" for x, y in self.route_points)

    def svg(self, color: str = FOREST, background: str | None = None, show_route: bool = False) -> str:
        bg = f'<rect width="108" height="108" fill="{background}"/>' if background else ""
        route = ""
        if show_route:
            sx, sy = self.route_points[0]
            gx, gy = self.route_points[-1]
            route = (
                f'<path d="{self.route_path_d()}" fill="none" stroke="{AMBER}" stroke-width="1.35" '
                'stroke-linecap="round" stroke-linejoin="round" stroke-dasharray="2.2 2.1"/>'
                f'<circle cx="{fmt(sx)}" cy="{fmt(sy)}" r="1.8" fill="{AMBER}"/>'
                f'<circle cx="{fmt(gx)}" cy="{fmt(gy)}" r="1.85" fill="{LEAF}"/>'
            )
        return (
            '<svg xmlns="http://www.w3.org/2000/svg" width="108" height="108" viewBox="0 0 108 108" '
            'role="img" aria-label="Circular maze G mark">'
            f'{bg}<g fill="none" stroke-linecap="round" stroke-linejoin="round">'
            f'{self.wall_markup(color=color)}</g>{route}</svg>'
        )

    def svg_group(self, color: str = FOREST) -> str:
        return f'<g fill="none" stroke-linecap="round" stroke-linejoin="round">{self.wall_markup(color=color)}</g>'


def save_svg(path: Path, content: str) -> None:
    path.write_text(content + "\n", encoding="utf-8")


def lockup_svg(maze: PolarMaze, dark: bool = False) -> str:
    bg = INK if dark else PAPER
    fg = PAPER if dark else FOREST
    wordmark = PAPER if dark else INK
    title = "Gtrack reverse lockup" if dark else "Gtrack lockup"
    mark = maze.svg_group(fg)
    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="300" height="108" viewBox="0 0 300 108" role="img" aria-label="{title}">
<rect width="300" height="108" fill="{bg}"/>
<g transform="translate(0 0)">{mark}</g>
<text x="121" y="66" fill="{wordmark}" font-family="system-ui, -apple-system, BlinkMacSystemFont, &quot;Segoe UI&quot;, sans-serif" font-size="39" font-weight="600" letter-spacing="-1.6">Gtrack</text>
</svg>'''


def mark_svg(maze: PolarMaze) -> str:
    return f'''<svg xmlns="http://www.w3.org/2000/svg" width="108" height="108" viewBox="0 0 108 108" role="img" aria-label="Gtrack circular maze G mark">
<title>Gtrack · circular maze G</title>
{maze.svg_group(FOREST)}
</svg>'''


def sample_svg(maze: PolarMaze, color: str, label: str, show_route: bool = False) -> str:
    svg = maze.svg(color=color, show_route=show_route)
    svg = svg.replace('width="108" height="108" viewBox="0 0 108 108"', 'width="100%" height="100%" viewBox="21 21 66 66"')
    svg = svg.replace('aria-label="Circular maze G mark"', f'aria-label="{html.escape(label, quote=True)}"')
    return svg


def format_variant_svg(maze: PolarMaze, color: str, viewbox: str = "21 21 66 66", route: bool = False) -> str:
    if route:
        return sample_svg(maze, color, "迷宫路径验证图", show_route=True)
    mark = maze.svg_group(color)
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{viewbox}" role="img" aria-label="Gtrack circular maze G">{mark}</svg>'


def variants() -> list[Variant]:
    return [
        Variant("sparse-top", "疏 · 上侧入口", "3 层通道 · 12 方位断墙", 3, 12, -28.0, 12),
        Variant("medium-top", "中 · 上侧入口", "4 层通道 · 16 方位断墙", 4, 16, -28.0, 1, (-128.0,)),
        Variant("dense-top", "密 · 上侧入口", "5 层通道 · 24 方位断墙", 5, 24, -33.0, 49),
        Variant("sparse-bottom", "疏 · 下侧入口", "3 层通道 · 12 方位断墙", 3, 12, 28.0, 73),
        Variant("medium-bottom", "中 · 下侧入口", "4 层通道 · 16 方位断墙", 4, 16, 28.0, 86, (-128.0,)),
        Variant("dense-bottom", "密 · 下侧入口", "5 层通道 · 24 方位断墙", 5, 24, 33.0, 109),
    ]


def make_maze(variant: Variant) -> PolarMaze:
    return PolarMaze(
        rings=variant.rings,
        radial_walls=variant.radial_walls,
        entry_angle=variant.entry_angle,
        exit_angle=0.0,
        gap_angles=variant.gap_angles,
        seed=variant.seed,
    )


def build_html() -> str:
    cards = []
    recommended_maze = None
    recommended_variant = None
    for variant in variants():
        maze = make_maze(variant)
        if variant.slug == "medium-top":
            recommended_maze = maze
            recommended_variant = variant
        rec = variant.slug == "medium-top"
        tag = '<span class="pick">推荐</span>' if rec else ""
        start_angle = maze.entry_angle
        route_cells = len(maze.solution)
        light_svg = sample_svg(maze, FOREST, variant.title)
        dark_svg = sample_svg(maze, PAPER, f"深墨底反白 · {variant.title}")
        mini_svg = sample_svg(maze, FOREST, f"36 px · {variant.title}")
        cards.append(f'''<article class="variant{' recommended' if rec else ''}">
  <header class="variant-head"><span class="index">{variants().index(variant)+1:02}</span><div class="variant-title"><h3>{html.escape(variant.title)}</h3><p>{html.escape(variant.descriptor)}</p></div>{tag}</header>
  <div class="samples">
    <div class="sample light">{light_svg}<span>白底 · 森林绿</span></div>
    <div class="sample dark">{dark_svg}<span>深墨底 · 白色反白</span></div>
    <div class="sample mini">{mini_svg}<span>36 px 小图</span></div>
  </div>
  <p class="variant-foot">入口 {start_angle:+.0f}° → 横杠内端 · 可通 {route_cells} 格</p>
</article>''')

    assert recommended_maze is not None and recommended_variant is not None
    path_svg = format_variant_svg(recommended_maze, FOREST, route=True)
    path_len = len(recommended_maze.solution)
    return f'''<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="color-scheme" content="light">
<title>Gtrack · 迷宫 G 标志 v2</title>
<style>
:root{{--forest:{FOREST};--leaf:{LEAF};--amber:{AMBER};--paper:#fff;--ink:{INK};--warm:#F3F4EF;--line:#DDE1D8;--muted:#68736A;--sans:system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}}
*{{box-sizing:border-box}}
body{{margin:0;background:var(--warm);color:var(--ink);font-family:var(--sans);-webkit-font-smoothing:antialiased}}
.page{{width:min(1160px,100%);margin:auto;padding:44px 24px 64px}}
.eyebrow{{margin:0 0 10px;color:#456543;font:700 10px/1.3 ui-monospace,SFMono-Regular,Consolas,monospace;letter-spacing:.15em}}
.hero{{display:grid;grid-template-columns:1.1fr .9fr;gap:30px;align-items:end;padding-bottom:24px;border-bottom:1px solid var(--line)}}
h1{{margin:0;font-size:clamp(36px,5vw,54px);line-height:1.02;letter-spacing:-.06em;font-weight:730}}
h1 span{{color:var(--forest)}}
.intro{{margin:0;color:#4E5A51;font-size:13px;line-height:1.8}}
.chips,.stats{{display:flex;flex-wrap:wrap;gap:7px;margin-top:14px}}
.chips span,.stats span{{padding:6px 9px;border:1px solid #D8DED4;border-radius:999px;background:#fff;color:#435248;font-size:10px;font-weight:650}}
section{{padding-top:30px}}
.section-head{{display:flex;justify-content:space-between;align-items:end;gap:18px;margin-bottom:14px}}
h2{{margin:0;font-size:22px;letter-spacing:-.045em}}
.section-head p{{max-width:520px;margin:0;color:var(--muted);font-size:11px;line-height:1.65;text-align:right}}
.ref-note{{display:grid;grid-template-columns:repeat(4,1fr);gap:8px;margin:16px 0 0}}
.ref-note div{{padding:12px 13px;border:1px solid var(--line);border-radius:13px;background:#FAFBF8}}
.ref-note strong{{display:block;font-size:15px;letter-spacing:-.03em}}
.ref-note small{{display:block;margin-top:4px;color:var(--muted);font-size:9px;line-height:1.5}}
.matrix{{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px}}
.variant{{min-width:0;padding:15px;border:1px solid #DDE0D8;border-radius:18px;background:#fff;box-shadow:0 5px 17px rgba(23,32,29,.035)}}
.variant.recommended{{border-color:#8EAA80;box-shadow:0 7px 22px rgba(50,85,44,.105)}}
.variant-head{{display:flex;align-items:center;gap:10px;margin-bottom:12px}}
.index{{display:grid;place-items:center;width:30px;height:30px;flex:0 0 30px;border-radius:10px;background:#263C2E;color:#fff;font:700 10px ui-monospace,SFMono-Regular,Consolas,monospace}}
.variant-title h3{{margin:0;font-size:14px;line-height:1.2;letter-spacing:-.025em}}
.variant-title p{{margin:3px 0 0;color:var(--muted);font-size:9px}}
.pick{{margin-left:auto;padding:5px 8px;border-radius:999px;background:#E8F1E2;color:#31562E;font-size:9px;font-weight:750}}
.samples{{display:grid;grid-template-columns:1fr 1fr .62fr;gap:7px}}
.sample{{display:flex;min-width:0;min-height:132px;flex-direction:column;justify-content:center;align-items:center;gap:5px;border:1px solid rgba(23,32,29,.06);border-radius:14px}}
.sample svg{{display:block;width:104px;height:104px;max-width:100%;overflow:visible}}
.sample span{{color:#69736B;font-size:8px;font-weight:650;white-space:nowrap}}
.sample.dark{{background:var(--ink);border-color:#2B3831}}
.sample.dark span{{color:#D2D8D1}}
.sample.mini{{background:#F2F4EF}}
.sample.mini svg{{width:36px;height:36px}}
.variant-foot{{margin:9px 1px 0;color:#738075;font-size:9px}}
.recommend{{display:grid;grid-template-columns:minmax(0,.9fr) minmax(320px,1.1fr);align-items:center;gap:22px;padding:20px;border:1px solid #D5DED0;border-radius:20px;background:#EFF4EB}}
.recommend h3{{margin:0 0 7px;font-size:19px;letter-spacing:-.04em}}
.recommend p{{margin:0;color:#4E5B51;font-size:11px;line-height:1.8}}
.recommend strong{{color:#2D4F2B}}
.solution{{display:grid;grid-template-columns:150px 1fr;align-items:center;gap:14px;padding:10px 14px;border:1px solid #D9E2D4;border-radius:15px;background:#FAFBF8}}
.solution svg{{display:block;width:140px;height:140px}}
.solution p{{margin:0;color:#536055;font-size:10px;line-height:1.8}}
.solution b{{color:#293C2C}}
.route-key{{display:flex;align-items:center;gap:7px;margin-top:9px;color:#5F695F;font-size:9px}}
.dash{{width:27px;border-top:2px dashed var(--amber)}}
.footer{{margin-top:22px;padding-top:13px;border-top:1px solid var(--line);color:#778078;font-size:9px;line-height:1.7}}
@media(max-width:760px){{.page{{padding:30px 15px 42px}}.hero{{grid-template-columns:1fr;gap:13px}}.section-head{{display:block}}.section-head p{{margin-top:6px;text-align:left}}.ref-note{{grid-template-columns:repeat(2,1fr)}}.matrix{{grid-template-columns:1fr}}.recommend{{grid-template-columns:1fr}}}}
@media(max-width:420px){{.variant{{padding:11px}}.samples{{grid-template-columns:1fr 1fr .62fr;gap:5px}}.sample{{min-height:115px}}.sample svg{{width:90px;height:90px}}.sample.mini svg{{width:36px;height:36px}}.solution{{grid-template-columns:110px 1fr;padding:8px}}.solution svg{{width:108px;height:108px}}}}
</style>
</head>
<body><main class="page">
<header class="hero">
  <div><p class="eyebrow">GTRACK / MAZE MARK / V2</p><h1><span>Gtrack</span><br>迷宫 G</h1><div class="chips"><span>同心回环</span><span>径向短墙</span><span>右侧开口</span><span>明确横杠</span></div></div>
  <p class="intro">把参考图的圆形迷宫结构放进大写 G 的粗笔画：外轮廓右侧留口，横杠跨过开口；笔画内由同心环墙和径向短墙构成可走通道。绿色粗外圈与横杠承担 36 px 下的字母识别，细墙承担近看时的迷宫质感。</p>
</header>
<section><div class="section-head"><h2>参考图密度拆解</h2><p>参考图的通道感来自“连续弧墙 + 反复换层”的组合，径向墙端点不齐，形成可读的转弯和断口。</p></div>
  <div class="ref-note"><div><strong>约 4 道</strong><small>可见同心墙，包含外圈与内侧环线</small></div><div><strong>约 10–14 处</strong><small>径向短墙，角间距大致 25°–35°</small></div><div><strong>约 1 : 2</strong><small>线宽对通道净距，通道显著宽于墙线</small></div><div><strong>断口有序</strong><small>弧墙开口与短墙错位后，路径能换环层</small></div></div>
</section>
<section><div class="section-head"><h2>6 个几何变体</h2><p>疏 / 中 / 密各两版，变化入口在 G 右侧开口的上端或下端。每版同时检查白底、深墨反白和 36 px 真实尺寸。</p></div>
<div class="matrix">{''.join(cards)}</div></section>
<section><div class="section-head"><h2>推荐方案与通路验证</h2><p>推荐 02 · 中密度，上端入口。保留参考图的环形节奏，同时让外圈和 G 横杠在小尺寸下先被读到。</p></div>
  <div class="recommend"><div><p class="eyebrow">PICK / 02</p><h3>4 层通道 · 16 方位断墙</h3><p>外径 62 px，笔画主体落在中心 <strong>66 × 66</strong> 安全区；主轮廓线 3.4 px，迷宫墙约 1.5 px，净通道约为细墙宽的两倍。入口置于右上端，亮绿点标横杠内端终点。36 px 样图以裁切安全区视图检查，外 G 与横杠仍保持连续清楚。</p><div class="stats"><span>入口 {recommended_maze.entry_angle:+.0f}°</span><span>路径 {path_len} 格</span><span>疏 / 中 / 密可调</span></div></div>
  <div class="solution">{path_svg}<div><p><b>入口 → 终点</b><br>从 G 右上开口进入外环，沿通道换层到内圈缺口，再走到横杠内端。极坐标迷宫以 BFS 求路，当前路线经过 <b>{path_len} 个单元</b>，入口和终点连通。</p><div class="route-key"><i class="dash"></i>橙色虚线为求解路径</div></div></div>
</div></section>
<p class="footer">色彩：森林绿 {FOREST} · 亮绿 {LEAF} · 深墨 {INK}。迷宫墙以 SVG path 逐段生成，不用滤镜、外链资源或手工拼接路径。小图样例以中心 66 × 66 安全区裁切到 36 px 显示。</p>
</main></body></html>'''


def render_png(svg_path: Path, png_path: Path, width: int, height: int) -> None:
    subprocess.run(
        ["rsvg-convert", "-w", str(width), "-h", str(height), "-o", str(png_path), str(svg_path)],
        check=True,
    )


def generate_assets(output_dir: Path) -> None:
    recommended = make_maze(variants()[1])
    lockup_path = output_dir / "logo-g-maze-v2.svg"
    mark_path = output_dir / "logo-g-maze-v2-mark.svg"
    html_path = output_dir / "logo-g-maze-v2.html"
    save_svg(lockup_path, lockup_svg(recommended))
    save_svg(mark_path, mark_svg(recommended))
    html_path.write_text(build_html(), encoding="utf-8")

    dark_path = output_dir / ".logo-g-maze-v2-dark-render.svg"
    save_svg(dark_path, lockup_svg(recommended, dark=True))
    render_png(lockup_path, output_dir / "logo-g-maze-v2.png", 900, 324)
    mark_render_path = output_dir / ".logo-g-maze-v2-mark-render.svg"
    save_svg(mark_render_path, recommended.svg(background=PAPER))
    render_png(mark_render_path, output_dir / "logo-g-maze-v2-mark.png", 324, 324)
    mark_render_path.unlink(missing_ok=True)
    render_png(dark_path, output_dir / "logo-g-maze-v2-dark.png", 900, 324)
    dark_path.unlink(missing_ok=True)


def parse_angles(raw: str) -> tuple[float, ...]:
    if not raw.strip():
        return ()
    return tuple(float(part.strip()) for part in raw.split(",") if part.strip())


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rings", type=int, default=4, help="radial channel layers (minimum 3)")
    parser.add_argument("--radial-walls", type=int, default=16, help="number of angular sectors / radial wall positions")
    parser.add_argument("--outer-diameter", type=float, default=OUTER_R * 2, help="outer G diameter inside the 108x108 SVG viewBox")
    parser.add_argument("--stroke-width", type=float, default=3.4, help="bold outer rail and G bar width")
    parser.add_argument("--wall-width", type=float, default=None, help="thin maze wall width; default scales with channel width")
    parser.add_argument("--open-angle", type=float, default=OPEN_ANGLE, help="right-side G opening in degrees")
    parser.add_argument("--bar-length", type=float, default=BAR_LENGTH, help="horizontal crossbar length in viewBox units")
    parser.add_argument("--inner-diameter", type=float, default=INNER_R * 2, help="inner circular boundary diameter")
    parser.add_argument("--entry-angle", type=float, default=-28.0, help="entrance angle inside the right-side opening; negative is upper")
    parser.add_argument("--exit-angle", type=float, default=0.0, help="inner-ring exit angle; 0 aligns with horizontal G bar")
    parser.add_argument("--gap-angles", default="", help="comma-separated angles for extra radial passages between ring layers")
    parser.add_argument("--color", default=FOREST, help="maze wall color")
    parser.add_argument("--accent-color", default=LEAF, help="G bar endpoint accent color")
    parser.add_argument("--seed", type=int, default=1, help="deterministic maze seed")
    parser.add_argument("--svg", type=Path, help="write one generated 108x108 SVG here")
    parser.add_argument("--output-dir", type=Path, default=BASE_DIR, help="directory for standard deliverables")
    parser.add_argument("--deliverables", action="store_true", help="generate the comparison HTML, recommended SVGs, and PNGs")
    parser.add_argument("--path-svg", type=Path, help="write one path-solution SVG here")
    return parser


def main() -> None:
    args = build_arg_parser().parse_args()
    outer_radius = args.outer_diameter / 2.0
    inner_radius = args.inner_diameter / 2.0
    maze = PolarMaze(
        rings=args.rings,
        radial_walls=args.radial_walls,
        entry_angle=args.entry_angle,
        exit_angle=args.exit_angle,
        gap_angles=parse_angles(args.gap_angles),
        seed=args.seed,
        outer_radius=outer_radius,
        inner_radius=inner_radius,
        open_angle=args.open_angle,
        bar_length=args.bar_length,
        stroke_width=args.stroke_width,
        wall_width=args.wall_width,
        accent_color=args.accent_color,
    )
    if args.svg:
        content = maze.svg(color=args.color)
        save_svg(args.svg, content)
    if args.path_svg:
        save_svg(args.path_svg, maze.svg(color=args.color, show_route=True))
    if args.deliverables:
        args.output_dir.mkdir(parents=True, exist_ok=True)
        generate_assets(args.output_dir)
    if not args.svg and not args.path_svg and not args.deliverables:
        print(maze.svg(color=args.color))
    print(f"Solved: {len(maze.solution)} cells, entry {maze.entry_angle:+.1f}°, exit {maze.sector_center(maze.exit_col):+.1f}°")


if __name__ == "__main__":
    main()
