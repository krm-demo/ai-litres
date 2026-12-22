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

    def box(self, x, y, w, h, kind, lines, dashed=False):
        fill, stroke = COLORS[kind]
        dash = ' stroke-dasharray="6 4"' if dashed else ""
        self.parts.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="8" fill="{fill}" stroke="{stroke}" '
                          f'stroke-width="1.5"{dash}/>')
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


def components(name, title, planned):
    """Who calls whom; the badge (role) and the doors (resource policies) that allow each call."""
    s = Svg(1000, 470, title)
    step = 330 if not planned else 250
    y = 90
    s.box(20, y, 150, 70, "person", ["Visitor or you", "browser, curl"])
    x = 20
    if planned:
        s.box(270, y, 170, 70, "aws", ["CloudFront", "books.krm-demo.org"])
        s.box(270, 250, 170, 84, "door", ["Firewall (WAF)", "max 300 requests", "per IP in 5 minutes"])
        s.arrow(355, 250, 355, 162)
        s.arrow(170, y + 35, 268, y + 35)
        s.text(219, y + 25, "HTTPS", 12, SOFT)
        lam = 560
        s.arrow(440, y + 35, lam - 2, y + 35)
        s.text(499, y + 25, "signed by AWS", 12, SOFT)
    else:
        lam = 420
        s.arrow(170, y + 35, lam - 2, y + 35)
        s.text(294, y + 25, "HTTPS, public address", 12, SOFT)
    s.box(lam, y, 170, 70, "aws", ["Lambda", "ai-litres-api:live"])
    s.box(830, y, 150, 70, "aws", ["DynamoDB table", "ai-litres-books"])
    s.arrow(lam + 170, y + 35, 828, y + 35)
    s.text((lam + 170 + 830) / 2, y + 25, "5 actions" if planned else "5 actions on this table", 12, SOFT)
    guest = ["Lambda's guest list", "only this CloudFront", "may call"] if planned else ["Lambda's guest list", "everybody may call", "the address"]
    dx = lam - 130 + (40 if planned else 0)
    s.box(dx, 250, 170, 84, "door", guest)
    s.arrow(dx + 120, 250, lam + 30, y + 72)
    s.box(lam + 90, 250, 170, 84, "badge", ["FunctionRole", "worn by the Lambda", "opens table and log"])
    s.arrow(lam + 160, 250, lam + 130, y + 72)
    s.box(830, 250, 150, 84, "aws", ["CloudWatch log", "/aws/lambda/", "ai-litres-api"])
    s.arrow(lam + 170, y + 60, 832, 262)
    s.text(20, 40, title, 18, INK, "start", "600")
    for i, (kind, label) in enumerate([("person", "a person"), ("aws", "an AWS component"),
                                       ("badge", "a role: what its wearer may do"),
                                       ("door", "a guest list or guard: who may come in")]):
        lx = 20 + [0, 130, 310, 570][i]
        fill, stroke = COLORS[kind]
        s.parts.append(f'<rect x="{lx}" y="410" width="18" height="18" rx="4" fill="{fill}" stroke="{stroke}"/>')
        s.text(lx + 26, 424, label, 13, SOFT, "start")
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


components("components-today.svg", "Live today", False)
components("components-domain.svg", "With books.krm-demo.org (prepared, not live)", True)

sequence("request-today.svg", "Live today: you mark a book as finished",
         [("person", ["You", "with the owner's key"]), ("aws", ["Lambda", "ai-litres-api:live"]),
          ("aws", ["IAM"]), ("aws", ["DynamoDB", "ai-litres-books"])],
         [(0, 1, "PATCH /api/v1/books/101 + key", "call"),
          (1, 1, "Guest list: everybody may call", "door"),
          (1, 2, "I am ai-litres-api, my role please", "call"),
          (2, 2, "Trust policy: Lambda may wear FunctionRole", "badge"),
          (2, 1, "short-lived credentials", "answer"),
          (1, 1, "Our code: is the key right? (not IAM)", "person"),
          (1, 3, "UpdateItem, signed as FunctionRole", "call"),
          (3, 3, "FunctionRole allows UpdateItem here", "badge"),
          (3, 1, "the changed book", "answer"),
          (1, 0, "200 and the book as JSON", "answer")])

sequence("request-domain.svg", "With books.krm-demo.org (prepared, not live): the same request",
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
