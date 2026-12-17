<div align="center">

<img src="docs/logo.png" width="96" alt="Mancat logo">

# Mancat

Manga, manhwa and manhua reader for Android.

[![License](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)
![Android](https://img.shields.io/badge/Android-8.0%2B-green)

</div>

<img src="docs/preview.png" alt="Home, series page and series details">

## Download

Get the APK from [Releases](https://github.com/mankidev/mancat/releases/latest), or add it to [Obtainium](https://github.com/ImranR98/Obtainium) to get updates when a new version is out.

[<img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/mankidev/mancat)

## Features

- Series details from AniList, MyAnimeList, MangaDex and MangaUpdates
- Chapters in your language first, then English, then raw
- Live translation of speech bubbles
- Similar series from several recommendation lists
- Gallery, public user lists and a private library (hold the heart to save, spread two fingers in Library to see it)
- Sources come from a repository you add in Settings

## How it works

<img src="docs/flow.png" alt="How a series opens, how search and similar series work, and how the reader translates a page">

## Building

On Android with [Termux](https://termux.dev):

```sh
pkg install openjdk-21 aapt aapt2 apksigner zip python
./build.sh
```

A TMDB key in `~/keys/mancat.env` (`TMDB=<your key>`) turns on anime backdrops. The build works without it.

## Disclaimer

Mancat ships without sources. The developer has no affiliation with the sites a source repository points to.

## License

GPL-3.0-or-later. Third-party components are listed in [NOTICE](NOTICE).
