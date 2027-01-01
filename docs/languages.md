# Translate Sightline

Each language is one file in [`languages`](../shared/src/commonMain/composeResources/files/languages): `zh.po`, `es.po`, `nb.po`, `nl.po`. A `.po` file is the
usual form for translations. You can edit it in a text editor, in [Poedit](https://poedit.net), or in the browser on GitHub.

## Correct a text

Find the English text, change the line below it, and send a pull request. No tool is needed.

    #: shared/src/commonMain/kotlin/sightline/ui/ConnectScreen.kt
    msgid "Forget %1?"
    msgstr "¿Olvidar %1?"

- `%1`, `%2` are values: a name, a number. Keep each of them. They may change their places.
- The line with `#:` tells where the text comes from.
- An empty `msgstr ""` shows the English text.

## Add a language

1. Copy [`template.pot`](template.pot) into that folder as `<code>.po`, for example `de.po`. The code is the one of [ISO 639](https://www.loc.gov/standards/iso639-2/php/code_list.php). If a
   language has two scripts or differs between countries, the script or the country goes behind it: `zh-Hant.po`, `pt-BR.po`.
2. Write the code into the line `"Language: \n"` at the top.
3. Translate. You need not do all of it: the rest stays English.
4. Add the code and the name of the language, as its speakers write it, to `languages` in
   [`Language.kt`](../shared/src/commonMain/kotlin/sightline/Language.kt).
5. Run `python3 tools/languages.py`. It checks the values, tells what is still open, and writes the files that Android and iOS need.
6. Send a pull request with all changed files. If you cannot run the tool, say so there, and somebody else does it.

To see the result, run `./gradlew :shared:run` and choose the language under Settings. `LanguagesTest` walks through the app in each language, fails if an English
text with a translation is on a screen, and saves the screens in `shared/build/screens`.

## The words of a camera

Users compare the app with the menu of their camera. So a setting has the name that the menu gives it, and not a new one. The manuals have these names:
[Nikon](https://onlinemanual.nikonimglib.com/zf/en/), [Canon](https://cam.start.canon/en/), [Sony](https://helpguide.sony.net/). Change the language in the address of the page.

Where the makers differ, an entry with `msgctxt` has the word of one maker. It comes after the usual one, and the app takes it while a camera of this maker
is connected:

    msgid "Neutral"
    msgstr "中性"

    msgctxt "Nikon"
    msgid "Neutral"
    msgstr "自然"

`msgctxt` is `"Nikon"`, `"Canon"` or `"Sony"`.

No native speaker of Spanish, Norwegian or Dutch has read the texts yet, so corrections are welcome. These names were not in a manual:

| Language | Not checked |
|---|---|
| All | Eight of the 20 creative Picture Controls of Nikon (Somber, Dramatic, Silence, Bleached, Melancholic, Pure, Denim, Toy), and modes that only older cameras of Canon and Sony have |
| Dutch | The names in the menus of a Nikon. Its Dutch manual is a machine translation. The Picture Controls are from the Dutch help of NX Studio |
| Norwegian | The names in the menus of Nikon and Canon. The Norwegian manual of Nikon is a machine translation, and we found none of Canon |

## Numbers

English has two forms, "1 file" and "%1 files", and each is a text of its own. If your language has more, use a form that fits all numbers, for example the
word for "Files" and then `: %1`.

## For developers

- Write the English text into the code, and around it `tr("…")`. Values go in as `%1`: `tr("Delete %1?", file.name)`, never as `"Delete ${file.name}?"`.
- Write whole sentences. Do not put a sentence together out of parts, because the order of words differs between languages.
- A driver gives plain English names, and the app shows them with `label(…)`. It also translates a text out of several names, like `RAW + JPEG Fine`.
- Compare English names in the code, and translate only what the user sees.
- After a change, run `python3 tools/languages.py`. It finds the new texts and adds them to all files. The tests fail if you forget it.
