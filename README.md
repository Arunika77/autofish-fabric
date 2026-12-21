# Auto Fishing (Fabric 26.2 dan 26.3)

Mod klien untuk memancing otomatis, termasuk pancingan Magic Fishing (addon Slimefun versi mybezo): tarik, lempar lagi,
isi umpan, dan simpan hasil ke player vault.

## Memasang

Unduh jar dari [Releases](https://github.com/Arunika77/autofish-fabric/releases): `autofish-<versi>.jar` untuk Minecraft
26.2, `autofish-<versi>+26.3.jar` untuk 26.3. Butuh Fabric Loader 0.20.1 ke atas, Fabric API, dan Java 25. Mod Menu
opsional. Sebagian server melarang memancing otomatis, jadi cek aturannya dulu.

## Auto storage

Berjalan saat sesi memancing aktif dan slot inventory kosong tinggal 1 atau 0. Kail ditarik, PV dibuka satu per satu,
lalu memancing dilanjutkan.

| Tempat | Isi |
|---|---|
| PV 1 sampai 6 | Ikan. Tiap jenis punya satu slot tetap, lihat [docs/peta-slot-ikan.md](docs/peta-slot-ikan.md) |
| PV 7 | Fish Pellet. Juga sumber isi ulang hotbar 2 dan 3 |
| PV 8 | Semua yang bukan ikan, pellet, pancingan Magic Fishing, atau Bait Bag |
| Hotbar 1 | Pancingan, tidak pernah disentuh |
| Hotbar 2 dan 3 | Pellet |
| Hotbar 4 sampai 9 dan tas | Ikan. Barang lain di sini ikut masuk PV 8, jadi jangan simpan alat di sini |

Pembuangan lewat `/disposal` hanya untuk ikan yang ID Slimefun-nya ada di katalog dan yang slot PV-nya terbaca 64 saat
PV itu dibuka di putaran yang sama. Kalau ada PV yang tidak terbuka, bukan PV yang diminta, tertutup di tengah jalan,
menolak barang, atau penuh (PV 7 dan 8), tidak ada yang dibuang di putaran itu.

Ikan yang tersimpan di slot yang salah di PV 1 sampai 6 dipindahkan ke slotnya sendiri saat PV itu dibuka. Barang yang
bukan ikan dibiarkan: ikan pemilik slotnya tetap di tas dan letaknya dilaporkan di chat.

Tombol "Store to PV" di bawah panel inventory menjalankan putaran yang sama kapan saja, misalnya sesudah mengambil ikan
dari peti. AutoFish tidak perlu menyala.

Kalau penyimpanan gagal, memancing tetap berhenti dan dicoba lagi sesudah 30 detik, lalu makin jarang sampai 5 menit.

## Command

- `/autofish check` membuka PV 1 sampai 8 tanpa memindahkan apa pun, lalu melaporkan slot ikan yang ditempati barang lain.
- `/autofish store` menjalankan satu putaran penyimpanan sekarang.

## Setelan

Di Mod Menu: Auto Storage dan Dispose Excess Fish. Di `config/autofish.json` juga ada `storageFreeSlots` (1),
`storageClickDelay` (3 tick), `vaultCommand` (`pv`), dan `disposalCommand` (`disposal`).

## Membangun dan menguji

Butuh JDK 25 di `JAVA_HOME`.

- `./gradlew build` menjalankan uji unit dan membuat `build/libs/autofish-<versi>.jar`.
- `./gradlew build -Pmc=26.3` membuat jar untuk 26.3 dari kode yang sama. Opsi itu juga berlaku untuk `runE2e`,
  dengan folder `run-e2e-26.3`.
- `./gradlew runE2e` menyalakan game dev dengan `/pv` dan `/disposal` tiruan (`src/e2e`). Butuh satu dunia
  singleplayer di `run-e2e/saves/uji` dan `run-e2e/options.txt` berisi `onboardAccessibility:false` dan
  `pauseOnLostFocus:false`. Hasilnya baris `[e2e] PASS/FAIL` di log.
- `tools/buat_katalog_ikan.py` membangkitkan ulang katalog. Urutan lama dipertahankan, ikan baru masuk di akhir.

## Kredit

ID dan nama ikan di katalog berasal dari addon Slimefun [Magic Fishing](https://github.com/mybezo/Magic-Fishing) buatan
mybezo (GPL-3.0). Mod ini tidak memuat kode addon tersebut.
