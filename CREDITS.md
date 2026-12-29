# Base project

Barf Suite began as a fork of **Open Suite** by Scott Sturrock
([scottsturrock](https://github.com/scottsturrock/open-suite)), licensed AGPL-3.0.
Scott Sturrock and Open Suite's contributors are credited for the codebase as it
stood at the fork, in December 2026. Everything Barf Suite has been since the fork
(the remodel, the AI agent wired into the tools, every new feature, the packaging
and the hardening) is the work of OffSec30, creator of
[OffSec Blog](https://www.offsecblog.com/), as recorded in
[CONTRIBUTORS.md](CONTRIBUTORS.md).

# Icon credits

The Barf Suite application icon (`icon/barfsuite.svg`, the wordmark and the
rasterised copies under `src/barfsuite/ui/icons/`) is the project's own drawing:
a green skull on charcoal, with the wordmark beside it. It is
released under the same licence as the rest of the project.

# Bundled tools

Barf Suite drives these external tools, fetched on demand into the product rather
than packed into the jar:

- **OWASP ZAP** (Zed Attack Proxy), by the ZAP dev team / Checkmarx, licensed
  Apache 2.0. Source: https://github.com/zaproxy/zaproxy. Barf Suite runs ZAP with
  no user interface, as a headless scan engine on the loopback: its crawler
  (spider) and active-scan rules power Barf Suite's crawl and audit, and its
  findings are mapped into Barf Suite's own issue model and shown in Barf Suite's UI.
  Nothing of ZAP's interface is shown to the user. The engine is fetched by
  `fetch-zap.sh`. Apache 2.0 is compatible with Barf Suite's AGPL-3.0 licence.
- **Chromium**, the embedded testing browser, BSD-licensed open-source build,
  fetched by `fetch-browser.sh`, or by the application itself the first time
  the browser is opened on a machine that has none.

# Organisation logos

The logos in the "Free software" section are each organisation's
own mark, shown to credit and link to them. Trademarks remain the property of
their respective owners.

- **Electronic Frontier Foundation**, **Software Freedom Conservancy** and the
  **Free Software Foundation** logos are each organisation's own, from their
  websites.
- The **Open Source Initiative** keyhole is from Wikimedia Commons, licensed
  CC BY 2.5.
- The **Free Software Foundation Europe** logo is from Wikimedia Commons, by
  FSFE, licensed CC BY-SA 3.0.

# Contributors

Barf Suite is built by its community, and every contribution is credited. The
list of contributors and issue reporters lives in
[CONTRIBUTORS.md](CONTRIBUTORS.md), which is the single place it is kept.
