# Assemble le pack d'images de la Golf (rendus parallèles de render-views.py) : views.json + golf-vues.zip
# Usage : python3 pack-views.py <dossier des rendus> <numéro du pack> <zip de sortie>
import sys, os, json, zipfile, glob
src, num, zout = sys.argv[1], int(sys.argv[2]), sys.argv[3]
files = sorted(glob.glob(f"{src}/**/v*.webp", recursive=True))
states, elevs, angles = {}, set(), {}
for f in files:
    st, e, i = os.path.basename(f)[1:-5].rsplit('_', 2)
    elevs.add(int(e)); angles[st] = max(angles.get(st, 0), int(i) + 1)
infos = json.load(open(glob.glob(f"{src}/**/infos.json", recursive=True)[0]))
for f in glob.glob(f"{src}/**/infos.json", recursive=True):
    assert json.load(open(f)) == infos, "fiches différentes entre les rendus : " + f
# Animation d'ouverture (pack 2) : états « a<ouvrant><étape> » → {"FL": 3, …}
anim = {}
for st in angles:
    if st.startswith("a"): anim[st[1:-1]] = max(anim.get(st[1:-1], 0), int(st[-1]))
meta = {"pack": num, "w": 1280, "h": 640, "pw": 320, "ph": 160, "angles": angles, "elevs": sorted(elevs), "infos": infos, "anim": anim}
picks = sorted(glob.glob(f"{src}/**/p*.png", recursive=True))
with zipfile.ZipFile(zout, "w", zipfile.ZIP_STORED) as z:
    z.writestr("views.json", json.dumps(meta, ensure_ascii=False))
    for f in files + picks:
        z.write(f, os.path.basename(f))
print(len(files), "vues,", os.path.getsize(zout) // 1024 // 1024, "Mo")
# Mise à jour depuis le pack précédent (mêmes images fixes) : seulement ce qui change → golf-vues-maj.zip
# (views.json, cartes des pièces renumérotées, images de l'animation)
if len(sys.argv) > 4:
    with zipfile.ZipFile(sys.argv[4], "w", zipfile.ZIP_STORED) as z:
        z.writestr("views.json", json.dumps(meta, ensure_ascii=False))
        for f in [f for f in files if os.path.basename(f).startswith("va")] + picks:
            z.write(f, os.path.basename(f))
    print("mise à jour :", os.path.getsize(sys.argv[4]) // 1024 // 1024, "Mo")
