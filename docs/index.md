---
layout: default
title: Barf Suite
---

<section class="hero"><div class="wrap">
  <div class="htext">
    <h1>Barf Suite</h1>
    <div class="sub">A free, open-source alternative to Burp Suite</div>
    <p class="lead">Capture, inspect, replay and tamper with the traffic between a browser and a web application, then crawl and audit it for real vulnerabilities. One self-contained download, no licence gate, powered by the OWASP ZAP engine.</p>
    <div class="cta">
      <a class="btn btn-primary" href="https://github.com/OffSec30/barf-suite/releases/latest/download/barfsuite-x86_64.appimage">&#8681;&nbsp; Download for Linux</a>
      <a class="btn btn-primary" href="https://github.com/OffSec30/barf-suite/releases/latest/download/barfsuite-macos-arm64.dmg">&#8681;&nbsp; Download for Mac (Apple Silicon)</a>
      <a class="btn btn-primary" href="https://github.com/OffSec30/barf-suite/releases/latest/download/barfsuite-windows-x64.zip">&#8681;&nbsp; Download for Windows</a>
      <a class="btn btn-ghost" href="https://github.com/OffSec30/barf-suite/releases/latest">Go straight to releases</a>
    </div>
  </div>
  <div class="hshot">
    <a class="shot" href="images/shot-dashboard.png"><img src="images/shot-dashboard.png" alt="Barf Suite dashboard with a crawl and audit finished and the live table of the most serious vulnerabilities found"></a>
  </div>
</div></section>

<section class="osband" id="software-freedom"><div class="wrap">
  <div class="os-head">
    <h2>Free software</h2>
    <p>Barf Suite is free software, released under the GNU AGPL v3.0 with no licence gate on anything. We stand with the organizations that advance software freedom: if Barf Suite is useful to you, consider supporting them.</p>
  </div>
  <div class="os-logos">
    <a href="https://www.fsf.org/" title="Free Software Foundation"><img src="images/orgs/fsf.png" alt="Free Software Foundation"></a>
    <a href="https://opensource.org/" title="Open Source Initiative"><img src="images/orgs/osi.svg" alt="Open Source Initiative"></a>
    <a href="https://sfconservancy.org/" title="Software Freedom Conservancy"><img src="images/orgs/sfc.svg" alt="Software Freedom Conservancy"></a>
    <a href="https://fsfe.org/" title="Free Software Foundation Europe"><img src="images/orgs/fsfe.svg" alt="Free Software Foundation Europe"></a>
    <a href="https://www.eff.org/" title="Electronic Frontier Foundation"><img src="images/orgs/eff.svg" alt="Electronic Frontier Foundation"></a>
  </div>
</div></section>

<section class="band" id="features"><div class="wrap">
  <h2>Everything in one window</h2>
  <p class="lead">A proxy-first workspace with the whole toolset one click away, built around a detection engine that holds up.</p>
  <div class="grid">
    <a class="shot" href="images/shot-browser.png"><img src="images/shot-browser.png" alt="Barf Suite Proxy tab: the shared browser, Intercept and history in one view"></a>
    <ul class="checks">
      <li><span class="ic">{% include check.html %}</span><span><b>A complete proxy-first suite</b>Intercept, HTTP history, repeater, intruder, sequencer, decoder, comparer, an out-of-band collaborator and a full traffic logger.</span></li>
      <li><span class="ic">{% include check.html %}</span><span><b>Scanning that holds up</b>Crawl and audit for real vulnerabilities on the proven OWASP ZAP engine, with findings in a clear issue view and the evidence highlighted.</span></li>
      <li><span class="ic">{% include check.html %}</span><span><b>Guided from the start</b>Open or create a project at launch, then drive crawl-and-audit scans through a step-by-step wizard.</span></li>
      <li><span class="ic">{% include check.html %}</span><span><b>Scan configurations that fit the job</b>Pick a tier from Lightweight to Deep, or build a Custom scan with full control over crawl depth, attack strength and which inputs are tested.</span></li>
      <li><span class="ic">{% include check.html %}</span><span><b>Scope that keeps the noise out</b>Add a host or path to scope from the site map and the proxy offers to stop recording everything else. Filters on the site map and the history hide out-of-scope, not-found and static content, and a scan crawls and attacks only what the scope covers.</span></li>
      <li><span class="ic">{% include check.html %}</span><span><b>Newest first, everywhere</b>Every history in the suite, from the proxy and the Logger to Intruder results and Collaborator interactions, lists the latest entry at the top.</span></li>
      <li><span class="ic">{% include check.html %}</span><span><b>One self-contained file</b>Every release is one download per system (a Linux AppImage, a Mac disk image, a Windows zip) with its own runtime, the scan engine and the testing browser built in. Download it, run it, scan.</span></li>
      <li><span class="ic">{% include check.html %}</span><span><b>Open and hackable</b>Licensed under the GNU AGPL v3.0, so it stays open, with no licence gate on its core capabilities.</span></li>
      <li><span class="ic">{% include check.html %}</span><span><b>Built in the open</b>A <a href="https://github.com/OffSec30/barf-suite/blob/main/ROADMAP.md">public roadmap</a> with a reference code for every unbuilt feature, mirrored inside the app, and every contribution merged with full credit. Forked from Scott Sturrock's <a href="https://github.com/scottsturrock/open-suite">Open Suite</a>, the suite was remodelled 100% into its own product since the fork by the creator of <a href="https://www.offsecblog.com/">OffSec Blog</a>. An AI agent is wired into the suite's tools, with permission asked according to each tool's risk level: it runs entirely on this machine, works with the OpenAI-compatible provider you point it at (Ollama and LM Studio included), and its key lives in the project file, never printed to a log, an output or a report.</span></li>
    </ul>
  </div>
</div></section>

<section class="pad" id="screenshots"><div class="wrap">
  <div class="section-head">
    <h2>See it in action</h2>
    <p>A few views of the workspace. Click any screenshot for the full-size image.</p>
  </div>
  <div class="gallery">
    <a class="card" href="images/shot-agent.png"><img src="images/shot-agent.png" alt="Agent console with missions, playbooks and the composer"><div class="cap"><b>Agent console</b><span>Missions, playbooks and a chat that operates the suite with you. Every tool goes through the permission gate, and your messages steer the live turn.</span></div></a>
    <a class="card" href="images/shot-agent-settings.png"><img src="images/shot-agent-settings.png" alt="AI provider settings with presets and a masked key"><div class="cap"><b>Pluggable AI</b><span>GLM, OpenAI, Anthropic, Together, Grok, DeepSeek, or 100% local with Ollama and LM Studio. The key stays in the project, masked.</span></div></a>
  </div>
</div></section>

<section class="pad soft" id="get-started"><div class="wrap">
  <div class="section-head">
    <h2>Get started</h2>
    <p>One file. No Java to install, no parts missing: the runtime, the scan engine and the testing browser are inside it and set themselves up on first use.</p>
  </div>
  <div class="steps">
    <p style="text-align:center;margin-bottom:24px"><a class="btn btn-primary" href="https://github.com/OffSec30/barf-suite/releases/latest/download/barfsuite-x86_64.appimage">&#8681;&nbsp; Download the latest AppImage</a></p>
    <p>Or download and run it from a terminal with one command:</p>
    <pre class="copy"><code>wget https://github.com/OffSec30/barf-suite/releases/latest/download/barfsuite-x86_64.appimage &amp;&amp; chmod +x barfsuite-x86_64.appimage &amp;&amp; ./barfsuite-x86_64.appimage</code><button type="button" aria-label="Copy the command">Copy</button></pre>
    <p>You can also double-click the downloaded file in your file manager.</p>
    <p style="text-align:center;margin:32px 0 24px"><a class="btn btn-primary" href="https://github.com/OffSec30/barf-suite/releases/latest/download/barfsuite-macos-arm64.dmg">&#8681;&nbsp; Download for Mac (Apple Silicon)</a></p>
    <p>On a Mac with Apple Silicon (macOS 12 or later), open the disk image and drag <b>Barf Suite</b> to Applications. The app is not notarised by Apple, so the first start is refused once: open <b>System Settings &gt; Privacy &amp; Security</b>, click <b>Open Anyway</b> beside the note about Barf Suite, and confirm. It starts normally from then on. The Mac version is new: if something does not work on your Mac, please <a href="https://github.com/OffSec30/barf-suite/issues">open an issue</a>.</p>
    <p style="text-align:center;margin:32px 0 24px"><a class="btn btn-primary" href="https://github.com/OffSec30/barf-suite/releases/latest/download/barfsuite-windows-x64.zip">&#8681;&nbsp; Download for Windows</a></p>
    <p>On 64-bit Windows 10 or 11, unpack the zip anywhere and run <b>BarfSuite.exe</b> in the <b>BarfSuite</b> folder. Nothing is installed. The program is not signed, so Windows asks once before the first start: click <b>More info</b>, then <b>Run anyway</b>. The Windows version is new: if something does not work on your machine, please <a href="https://github.com/OffSec30/barf-suite/issues">open an issue</a>.</p>
  </div>
</div></section>

<section class="pad"><div class="wrap">
  <div class="section-head"><h2>Frequently asked</h2></div>
  <div class="faq">
    <div class="q"><b>Is there a free alternative to Burp Suite?</b><span>Yes. Barf Suite offers the intercepting-proxy workflow Burp users know, with Proxy, Repeater, Intruder, Collaborator, Sequencer, Decoder and Comparer, under the AGPL-3.0 with no paid tier.</span></div>
    <div class="q"><b>How does Barf Suite relate to OWASP ZAP?</b><span>It uses the OWASP ZAP engine for crawling and scanning and puts a familiar, recognisable interface on top: ZAP's detection in a proxy-first workspace.</span></div>
    <div class="q"><b>Which platforms does it run on?</b><span>Linux (one AppImage), Apple Silicon Macs (a disk image) and 64-bit Windows (a zip). Each download is self-contained, with the Java runtime, the scan engine and the testing browser inside.</span></div>
    <div class="q"><b>How big do project files get?</b><span>Small for what they hold. The crawl, your own traffic and every finding are kept in full; the audit's thousands of probe requests are kept as headers only, so a scan-heavy project is roughly a tenth of the size. Project &gt; Project size shows where the bytes go, Save copy writes a smaller copy with in-scope items only, and Settings &gt; Project can keep every probe body if you want it.</span></div>
    <div class="q"><b>Is it really free?</b><span>Yes, released under the GNU AGPL v3.0, with every capability open and nothing reserved for a paid edition.</span></div>
    <div class="q"><b>How do I contribute, and what is still to build?</b><span>The <a href="https://github.com/OffSec30/barf-suite/blob/main/ROADMAP.md">roadmap</a> lists every feature laid out in the interface but not implemented yet, each with a reference code. Pick one, open a pull request, and it is merged with full credit. See <a href="https://github.com/OffSec30/barf-suite/blob/main/CONTRIBUTING.md">CONTRIBUTING.md</a>.</span></div>
  </div>
</div></section>
