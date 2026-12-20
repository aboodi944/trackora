# Translations

English (`values/`) is the source. Arabic (`values-ar/`) is maintained by hand.
Spanish, French, Persian and Japanese are generated from the `.tsv` files here.

To add or change a string:
1. Edit `app/src/main/res/values/*.xml` (and `values-ar/`).
2. `python3 i18n/dump.py` refreshes `en.json`.
3. Add the key with its translation to `es.tsv`, `fr.tsv`, `fa.tsv` and `ja.tsv` (key, tab, text).
4. `python3 i18n/gen.py es` (and fr, fa, ja). It refuses to write anything when a key is
   missing or extra, or when placeholders such as `%1$d` differ from English.
