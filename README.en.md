# NetStatus — your internet status

Open it, see your network status, and optionally submit the report to GitHub so everyone can analyze Iran's filtering together.

NetStatus probes your current connection and reports which rung the network is on (0 = total blackout … 5 = open), a connectivity score out of 100, and the odds for each circumvention route: direct, secure DNS, WARP, Tor, Psiphon, your own Reality server, Cloudflare fronting, DNS tunnels, Telegram MTProto and offline messaging.

- **Web:** https://m4tinbeigi-official.github.io/NetStatus/ (browser-limited; no UDP/53, ports or SNI)
- **Desktop app:** Windows, macOS and Linux builds in [Releases](https://github.com/m4tinbeigi-official/NetStatus/releases), or `python3 netstatus_gui.py`
- **CLI / Android Termux:** `python3 netstatus.py --json`

Turn your VPN/proxy off first; the tool warns if it detects a local proxy or a non-Iran exit. Reports never include your IP unless you pass `--include-ip`. Submit reports through the in-app button (prefilled GitHub issue) and aggregate them with `scripts/analyze.py`.

MIT license. By [Rick Sanchez](https://t.me/m4tinbeigi). Persian README: [README.md](README.md)
