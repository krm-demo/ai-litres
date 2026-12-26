#!/usr/bin/env python3
"""Draws the diagrams of system-design.md: python3 docs/images/make-diagrams.py (no libraries needed)."""
from html import escape
from pathlib import Path

INK, SOFT, LINE = "#1b2430", "#5b6778", "#8a97aa"
COLORS = {"person": ("#fff7e0", "#c79a1b"), "aws": ("#eef3fb", "#123a73"), "badge": ("#e7f6ec", "#2c8a4b"),
          "door": ("#fdecea", "#c0392b")}
FONT = "font-family=\"'Segoe UI', 'Helvetica Neue', Arial, sans-serif\""


class Svg:
    def __init__(self, width, height, title):
        self.w, self.h, self.parts = width, height, []
        self.title = title

    def text(self, x, y, s, size=14, color=INK, anchor="middle", weight="400"):
        self.parts.append(f'<text x="{x}" y="{y}" font-size="{size}" fill="{color}" text-anchor="{anchor}" '
                          f'font-weight="{weight}">{escape(s)}</text>')

    def box(self, x, y, w, h, kind, lines):
        fill, stroke = COLORS[kind]
        self.parts.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="8" fill="{fill}" stroke="{stroke}" '
                          f'stroke-width="1.5"/>')
        top = y + h / 2 - (len(lines) - 1) * 9 + 5
        for i, line in enumerate(lines):
            self.text(x + w / 2, top + i * 18, line, 14 if i == 0 else 12, INK if i == 0 else SOFT,
                      weight="600" if i == 0 else "400")

    def arrow(self, x1, y1, x2, y2, dashed=False, color=INK):
        dash = ' stroke-dasharray="5 4"' if dashed else ""
        self.parts.append(f'<line x1="{x1}" y1="{y1}" x2="{x2}" y2="{y2}" stroke="{color}" stroke-width="1.5"{dash} '
                          f'marker-end="url(#arrow)"/>')

    def save(self, name):
        head = (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {self.w} {self.h}" width="{self.w}" '
                f'height="{self.h}" role="img" {FONT}>\n<title>{escape(self.title)}</title>\n'
                f'<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="7" markerHeight="7" '
                f'orient="auto"><path d="M0 0L10 5L0 10z" fill="{INK}"/></marker></defs>\n'
                f'<rect width="{self.w}" height="{self.h}" fill="#ffffff"/>\n')
        Path(__file__).with_name(name).write_text(head + "\n".join(self.parts) + "\n</svg>\n", encoding="utf-8")


def components(name, title):
    """Who calls whom; the badge (role) and the doors (guest list, firewall) that allow each call."""
    s = Svg(1000, 450, title)
    s.text(20, 40, title, 18, INK, "start", "600")
    s.box(20, 90, 150, 70, "person", ["Visitor or you", "browser, curl"])
    s.box(270, 90, 170, 70, "aws", ["CloudFront", "books.krm-demo.org"])
    s.box(560, 90, 170, 70, "aws", ["Lambda", "ai-litres-api:live"])
    s.box(830, 83, 150, 84, "aws", ["DynamoDB tables", "ai-litres-books", "ai-litres-reviews", "ai-litres-authors"])
    for x1, x2, label in [(170, 268, "HTTPS"), (440, 558, "signed by AWS"), (730, 828, "5 actions")]:
        s.arrow(x1, 125, x2, 125)
        s.text((x1 + x2) / 2, 115, label, 12, SOFT)
    s.box(270, 250, 170, 84, "door", ["Firewall (WAF)", "max 300 requests", "per IP in 5 minutes"])
    s.arrow(355, 250, 355, 162)
    s.box(460, 250, 170, 84, "door", ["Lambda's guest list", "only this CloudFront", "may call"])
    s.arrow(590, 250, 590, 162)
    s.box(645, 250, 170, 84, "badge", ["FunctionRole", "worn by the Lambda", "opens tables and log"])
    s.arrow(715, 250, 690, 162)
    s.box(835, 250, 145, 84, "aws", ["CloudWatch log", "/aws/lambda/", "ai-litres-api"])
    s.arrow(730, 150, 870, 248)
    for x, kind, label in [(20, "person", "a person"), (150, "aws", "an AWS component"),
                           (330, "badge", "a role: what its wearer may do"),
                           (590, "door", "a guest list or guard: who may come in")]:
        fill, stroke = COLORS[kind]
        s.parts.append(f'<rect x="{x}" y="390" width="18" height="18" rx="4" fill="{fill}" stroke="{stroke}"/>')
        s.text(x + 26, 404, label, 13, SOFT, "start")
    s.save(name)


def sequence(name, title, actors, steps):
    gap = 1000 / len(actors)
    s = Svg(1000, 150 + 46 * len(steps), title)
    s.text(20, 34, title, 18, INK, "start", "600")
    xs = [gap * (i + 0.5) for i in range(len(actors))]
    for x, (kind, lines) in zip(xs, actors):
        s.parts.append(f'<line x1="{x}" y1="104" x2="{x}" y2="{s.h - 20}" stroke="{LINE}" stroke-dasharray="3 4"/>')
        s.box(x - 85, 56, 170, 48, kind, lines)
    y = 140
    for a, b, label, kind in steps:
        if a == b:
            fill, stroke = COLORS[kind]
            w = max(200, len(label) * 6.6 + 24)
            left = min(max(xs[a] - w / 2, 8), 992 - w)
            s.parts.append(f'<rect x="{left}" y="{y - 14}" width="{w}" height="28" rx="6" fill="{fill}" stroke="{stroke}"/>')
            s.text(left + w / 2, y + 5, label, 12)
        else:
            end = xs[b] + (-3 if b > a else 3)
            s.arrow(xs[a], y + 8, end, y + 8, dashed=kind == "answer")
            s.text((xs[a] + xs[b]) / 2, y, label, 12, SOFT if kind == "answer" else INK)
        y += 46
    s.save(name)


components("components.svg", "Who calls whom, and what allows it")

sequence("request.svg", "You mark a book as finished",
         [("person", ["You", "with the owner's key"]), ("aws", ["CloudFront", "books.krm-demo.org"]),
          ("aws", ["Lambda", "ai-litres-api:live"]), ("aws", ["DynamoDB", "ai-litres-books"])],
         [(0, 1, "PATCH + key", "call"),
          (1, 1, "Firewall: too many requests? then 403", "door"),
          (1, 1, "Key moves to x-viewer-authorization", "aws"),
          (1, 2, "PATCH, signed by CloudFront", "call"),
          (2, 2, "Guest list: only our CloudFront", "door"),
          (2, 2, "Our code: is the key right? (not IAM)", "person"),
          (2, 3, "UpdateItem as FunctionRole", "call"),
          (3, 3, "FunctionRole allows UpdateItem", "badge"),
          (3, 2, "the changed book", "answer"),
          (2, 0, "200 and the book as JSON (through CloudFront)", "answer")])
