package app.tinyui

import androidx.core.content.FileProvider

/** Lends a downloaded file to the app that opens it (docs/native-api.md §19). Public only because Android creates it by name. */
class TinyUIFileProvider : FileProvider()
