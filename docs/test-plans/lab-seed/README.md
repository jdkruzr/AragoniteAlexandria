# Lab sample library

Loads public-domain books with highlights, empty inline and sticky notes (to draw into by hand), stars
and tags into the **productionLab** app's library (`/sdcard/AragoniteAlexandriaLab`). It never runs in
production: `LabSeedActivity` exists only in the `productionLab` source set.

```sh
# 1. Fetch books (Project Gutenberg, public domain) and plan annotations with exact offsets.
for id in 84 2701 1661; do curl -sSL -A Mozilla/5.0 -o $id.epub https://www.gutenberg.org/ebooks/$id.epub3.images; done
curl -sSL -A Mozilla/5.0 -o 1342.epub https://www.gutenberg.org/ebooks/1342.epub.noimages
python3 make_seed.py 1342.epub 84.epub 2701.epub 1661.epub      # writes seed.json

# 2. Push, open Alexandria Lab, then start the seeder (not exported: needs adb root).
adb shell mkdir -p /sdcard/Download/alexandria-seed
adb push seed.json *.epub /sdcard/Download/alexandria-seed/
adb shell am start -n com.aragonite.alexandria.productionlab/com.aragonite.alexandria.app.notes.LabSeedActivity
adb logcat -s LabSeed    # "Seeded 4 books and 21 annotations"
```

Command ids derive from the seed, so a rerun changes nothing. Bump `generation` in `seed.json` to
replace a previous generation's annotations. Quotes are unique single-line passages. Offsets mirror the
reader's `TextIndex` (all text under `<body>`, minus script/style), and the reader falls back to the
quote if they drift. Chapter names appear after a book has been opened once.
