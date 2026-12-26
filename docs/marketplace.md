# Marketplace listing, version 1.0.2

Ready-to-paste texts for the [Spotify Player page](https://plugins.jetbrains.com/plugin/33025-spotify-player). The description and the release notes are the same as in `src/main/resources/META-INF/plugin.xml`, which is the source: change them there first.

## Description

```html
Control Spotify without leaving your JetBrains IDE.<br/>
<ul>
    <li>Current track with cover art and progress bar</li>
    <li>Play / pause, next and previous</li>
    <li>Shuffle mode with a single click</li>
    <li>Real-time playback queue with cover art</li>
    <li>Click a track in the queue to play it</li>
    <li>Save / remove tracks (Liked Songs)</li>
    <li>Current track shown in the status bar</li>
</ul>
Works in any JetBrains IDE (IntelliJ IDEA, PhpStorm, WebStorm, PyCharm, GoLand, and more).<br/>
Requires Spotify Premium and your own Spotify app, created in the Spotify developer dashboard.
```

## Getting Started

The plugin interface is in Portuguese, so the button names below appear as they are on screen, with the translation next to them.

```html
<p>The plugin talks to Spotify through an app that you create in your own Spotify account. The plugin never asks for a client secret.</p>
<p><b>Before you start</b></p>
<ul>
    <li>You need Spotify Premium. Spotify requires it for apps in Development Mode, for playback controls, and for the queue.</li>
    <li>Spotify allows one Development Mode Client ID per developer. If you already have an app, add the Redirect URI below to it instead of creating another one.</li>
</ul>
<p><b>1. Create your Spotify app</b></p>
<ol>
    <li>Open <a href="https://developer.spotify.com/dashboard">developer.spotify.com/dashboard</a> and click <b>Create app</b>.</li>
    <li>Choose any name and description.</li>
    <li>Under <b>Redirect URIs</b>, add exactly <code>http://127.0.0.1:8888/callback</code>.</li>
    <li>Select <b>Web API</b> and save.</li>
    <li>Copy the <b>Client ID</b>.</li>
</ol>
<p><b>2. Connect the IDE</b></p>
<ol>
    <li>Open <b>Settings | Tools | Spotify Player</b>.</li>
    <li>Paste the Client ID. Keep the default Redirect URI.</li>
    <li>Click <b>Conectar ao Spotify</b> (Connect to Spotify) and authorize the app in your browser.</li>
</ol>
<p><b>3. Play something</b></p>
<ol>
    <li>Start a track in any Spotify app, so that Spotify has an active device.</li>
    <li>Open the <b>Spotify</b> tool window on the right side of the IDE.</li>
    <li>The current track also appears in the status bar. Click it to open the player.</li>
</ol>
<p><b>If the login does not finish</b></p>
<ul>
    <li>The Redirect URI must be the same in the IDE and in your Spotify app. <code>localhost</code> is not accepted.</li>
    <li>If port 8888 is in use, choose another port in both places, for example <code>http://127.0.0.1:8889/callback</code>.</li>
</ul>
```

## What's New in 1.0.2

```html
<b>1.0.2</b>
<ul>
    <li>No more deprecated or experimental IntelliJ Platform API usages.</li>
    <li>The IDE no longer waits for the network when you connect, disconnect, or when the Spotify session is renewed.</li>
    <li>Connection problems appear at the bottom of the player and the last track stays visible. Retries wait longer after each failure.</li>
    <li>All open projects share one Spotify polling loop, which slows down when the player is hidden.</li>
    <li>Player buttons use themed icons and have tooltips, accessible names, and keyboard focus.</li>
    <li>Better text contrast in the light and dark themes, and cover art that matches the screen resolution.</li>
    <li>Saving and removing tracks uses the current Spotify library endpoints, required for Spotify apps created since February 2026.</li>
    <li>A track you just saved or removed no longer flips back for a moment when an older answer from Spotify arrives.</li>
    <li>Settings: the link to the Spotify dashboard opens, and login errors appear next to the buttons instead of in a dialog.</li>
    <li>Changing the Client ID disconnects the current account, so connect again after changing it.</li>
    <li>The Redirect URI must use a loopback IP address. If yours uses <code>localhost</code>, change it to <code>http://127.0.0.1:8888/callback</code> in the plugin settings and in your Spotify app.</li>
</ul>
```

## Links

| Field | Value |
|---|---|
| Source code | https://github.com/edsuuu/spotify-jetbrains-plugin |
| Bug tracker | https://github.com/edsuuu/spotify-jetbrains-plugin/issues |
| License | https://opensource.org/licenses/MIT |

No email address: questions and bug reports go to GitHub issues.

## Screenshots to take

JetBrains recommends [1280 x 800 px, 16:10](https://plugins.jetbrains.com/docs/marketplace/jetbrains-marketplace-approval-guidelines.html) and a minimum of [1200 x 760 px](https://plugins.jetbrains.com/docs/marketplace/best-practices-for-listing.html). Use the same 16:10 ratio for all four. On a high-density display, 2560 x 1600 px keeps that ratio.

| # | What to show | Caption |
|---|---|---|
| 1 | IDE in a light theme, player open with a track playing and tracks in the queue | Player and queue in a light theme |
| 2 | The same window in a dark theme | Player and queue in a dark theme |
| 3 | **Settings, Tools, Spotify Player**, connected, with the Client ID hidden | Connect your own Spotify app in the settings |
| 4 | IDE with the current track in the status bar | Current track in the status bar |

Each picture must have:

- only the IDE window: no desktop, browser, or notifications;
- a sample project: no private code, project names, file paths, or account names;
- text that can be read without zooming.
