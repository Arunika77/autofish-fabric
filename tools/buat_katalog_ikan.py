"""[katalog-ikan] Bangkitkan katalog ikan Magic Fishing dan peta slot PV.

Pakai: py -3.14 -I -X utf8 tools/buat_katalog_ikan.py <magic_fishing_recipes.json> [folder log klien]

URUTAN ADALAH KONTRAK: nomor baris di fish_catalog.txt menentukan PV dan slot tetap tiap ikan. Skrip ini
mempertahankan urutan lama dan hanya menambah ikan baru di akhir, supaya isi PV yang sudah ada tetap cocok.
"""
import collections
import glob
import gzip
import json
import pathlib
import re
import sys

AKAR = pathlib.Path(__file__).resolve().parent.parent
KATALOG = AKAR / "src/main/resources/assets/autofish/fish_catalog.txt"
PETA = AKAR / "docs/peta-slot-ikan.md"
GRUP = ("mf_fish_minecraft", "mf_fish_slimefun")
SLOT_PV = 54
PV_IKAN = 6

data = json.load(open(sys.argv[1], encoding="utf-8"))
semua = data["items"].values() if isinstance(data["items"], dict) else data["items"]
ikan = {i["id"]: i for g in GRUP for i in semua if i.get("group") == g}

lama = []
if KATALOG.exists():
    lama = [b.split("\t")[0] for b in KATALOG.read_text(encoding="utf-8").splitlines() if b and b[0] != "#"]
    hilang = [i for i in lama if i not in ikan]
    if hilang:
        sys.exit(f"Ikan lama hilang dari data, urutan akan bergeser: {hilang}")
urut = lama + [i for i in ikan if i not in set(lama)]
if len(urut) > SLOT_PV * PV_IKAN:
    sys.exit(f"{len(urut)} jenis tidak muat di {PV_IKAN} PV")

KATALOG.parent.mkdir(parents=True, exist_ok=True)
KATALOG.write_text(
    "# [katalog-ikan] id<TAB>nama. Urutan menentukan slot PV: jangan diurutkan ulang, tambah hanya di akhir.\n"
    + "".join(f"{i}\t{ikan[i]['name']['text']}\n" for i in urut), encoding="utf-8", newline="\n")

baris = ["# Peta slot ikan", "",
         "Dibangkitkan oleh `tools/buat_katalog_ikan.py`. Baris dan kolom dihitung dari kiri atas layar PV.", ""]
for pv in range(PV_IKAN):
    isi = urut[pv * SLOT_PV:(pv + 1) * SLOT_PV]
    baris += [f"## PV {pv + 1} ({len(isi)} jenis)", "", "| Baris | Kolom | Ikan | Kelangkaan |", "|---|---|---|---|"]
    for n, i in enumerate(isi):
        lore = " ".join(x["text"] for x in ikan[i]["lore"])
        langka = re.search(r"Rarity: (\w+)", lore)
        baris.append(f"| {n // 9 + 1} | {n % 9 + 1} | {ikan[i]['name']['text']} | {langka[1] if langka else '?'} |")
    baris.append("")
PETA.parent.mkdir(exist_ok=True)
PETA.write_text("\n".join(baris), encoding="utf-8", newline="\n")
print("jenis:", len(urut), "per grup:", collections.Counter(ikan[i]["group"] for i in urut))
print("bahan dasar:", collections.Counter(ikan[i]["base"] for i in urut))

if len(sys.argv) > 2:  # cocokkan dengan ikan yang benar-benar tertangkap di server (hanya Epic/Legendary yang diumumkan)
    nama = {ikan[i]["name"]["text"].lower() for i in urut}
    tertangkap = collections.Counter()
    for p in glob.glob(sys.argv[2] + "/*.log.gz") + [sys.argv[2] + "/latest.log"]:
        buka = gzip.open if p.endswith(".gz") else open
        with buka(p, "rt", encoding="utf-8", errors="replace") as f:
            for b in f:
                m = re.search(r"You caught \w+ fish: (.+?)!", b)
                if m:
                    tertangkap[m[1]] += 1
    print("tertangkap di log:", sum(tertangkap.values()), "jenis:", len(tertangkap),
          "tak ada di katalog:", [k for k in tertangkap if k.lower() not in nama])
