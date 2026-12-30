"""Takes the pictures for the page and the guide out of a tour's results. shots.py <tour folder> <fresh folder>"""
import os, sys
from PIL import Image
T, F = sys.argv[1:3]; O = os.path.join(os.path.dirname(__file__), "..", "docs", "shots"); os.makedirs(O, exist_ok=True)
for a, b in {"home": "02-home", "files": "05-drawings", "push": "13-push", "shelf": "12-shelf", "space": "16-space", "tools": "15-tools", "selected": "11-selected", "twins": "17-twins", "computer": "21-computer", "two": "27-two-panes", "light": "24-light-home", "table": "n04-table", "tree": "n05-tree", "wall": "n07-wall", "peek": "n12-stay", "compare": "n18-compare", "clean": "n21-found", "alike": "n24-alike", "cards": "n28-push", "past": "n32-past", "views": "n03-ways"}.items():
    i = Image.open(f"{F if b[0] == 'n' else T}/{b}.png").convert("RGB"); k = 1600 if i.width > i.height else 720; i.resize((k, i.height * k // i.width), Image.LANCZOS).quantize(200, dither=Image.Dither.NONE).save(f"{O}/{a}.png", optimize=True)
