<div align="center">

<img src="docs/images/banner.svg" alt="Barf Suite: proxy, AI agent, shared browser, under your control" width="100%">

<br>

<img src="docs/images/badges/license.svg" alt="Licence AGPL-3.0">&nbsp;
<img src="docs/images/badges/engine.svg" alt="Engine OWASP ZAP">&nbsp;
<img src="docs/images/badges/java.svg" alt="Runtime Java 25">&nbsp;
<img src="docs/images/badges/platform.svg" alt="Windows, Linux, macOS">&nbsp;
<img src="docs/images/badges/lang.svg" alt="Language EN and PT-BR">&nbsp;
<img src="docs/images/badges/tools.svg" alt="Agent: 49 tools">&nbsp;
<img src="docs/images/badges/steer.svg" alt="Steering: live">&nbsp;
<img src="docs/images/badges/tests.svg" alt="842 tests passing">

<br><br>

**A full web-security bench in one window.**

Proxy, a shared browser and an AI agent that **tests the app in iteration alongside you**, from first recon to the final report, **under your control**.
It listens while it works: **steer the mission live, mid-turn, as many times as you want**. The agent serves the side-task, keeps the main line and moves findings across the whole bench in real time.

Remodelled end to end by the creator of [OffSec Blog](https://www.offsecblog.com/).

<br>

[What makes it different](#what-makes-it-different) · [Iteration](#the-iterative-method-two-testers-one-bench) · [A tour](#a-tour) · [The agent](#the-agent) · [The bench](#the-bench) · [Architecture](#architecture) · [Hardening](#security-and-privacy) · [Install](#getting-started)

<br>

<table>
<tr>
<td align="center" width="25%"><b>🕹️ Live steering</b><br><sub>talk to the agent <i>mid-turn</i>: it redirects or serves a side-task without dropping the mission</sub></td>
<td align="center" width="25%"><b>💀 Agent</b><br><sub>49 tools driving the whole suite, with permission asked by risk</sub></td>
<td align="center" width="25%"><b>🌐 Shared browser</b><br><sub>agent and proxy in <i>every</i> tab of the Chromium. You switch tabs, it follows</sub></td>
<td align="center" width="25%"><b>🛡️ Access modes</b><br><sub>Safe · Operational · Full Access</sub></td>
</tr>
<tr>
<td align="center" width="25%"><b>🧠 Memory & skills</b><br><sub>knowledge per project, folder-scoped missions, playbooks and subagents in parallel</sub></td>
<td align="center" width="25%"><b>🧳 One <code>.bsuite</code> file</b><br><sub>the whole test in one file: traffic, scope, issues, memory and keys</sub></td>
<td align="center" width="25%"><b>🏠 Local-first AI</b><br><sub>GLM, OpenAI, Anthropic, Grok, DeepSeek, or 100% local with Ollama and LM Studio</sub></td>
<td align="center" width="25%"><b>📦 Portable</b><br><sub>Java runtime included, one download per OS, click and scan</sub></td>
</tr>
</table>

</div>

---

## What makes it different

Barf Suite is not a proxy with a chat bolted on. The agent **is** the suite, and it was rebuilt that way from the ground up:

- **🕹️ Steer the mission live.** No waiting for the turn to end. Type while the agent works and it decides on the spot: a **redirect** pivots the plan in one line, a **side-task** gets served and the main line resumes. Send as many interjections as you like; nothing is dropped, and the transcript marks each one *steered into the live turn*. Say stop and the queue parks. Nothing runs until you say go.
- **🔁 It tests in iteration, with you.** The agent does not fire one command and stop: it clicks, reads what came back, adjusts and clicks again, round after round, on the same bench where you test by hand. [The method, and why it matters](#the-iterative-method-two-testers-one-bench), below.
- **🧬 One organism, findings move in real time.** The agent watches the traffic it generates and moves anything interesting the moment it appears: a request worth replaying goes to `repeater_send`, an attackable parameter goes to Intruder, a decoded token goes to the Decoder, a curious oddity gets `flag_flow`-ed for the report, all while the enumeration continues.
- **🌐 The agent in every browser tab.** The `browser_tabs` tool lists the open tabs and aims any of them in navigate, click, type, read and screenshot. Without an index it acts on the tab of the last action: **you switch tabs mid-mission and the agent follows you**. Intercept arms per tab, so it reaches the whole browser.
- **🔌 The whole suite wired to the chat.** Bridge tools read and fire the Repeater (`repeater_send`), configure and launch the Intruder (`intruder_configure` · `intruder_start`), diff two flows (`compare_flows`), transform data (`decoder_transform`), test a live socket (`ws_send_frame`), read the site map, scope, issues, Organizer and Collaborator, push any flow to a tab (`send_to_tab`) and launch crawl + audit (`launch_scan`).
- **✨ Real response rendering.** The Render tab opens the capture in the shared browser: real origin, real cookies, real proxy route, CSS, images and scripts loading the way the target would load them. The inline preview remains as the fallback.
- **🧠 Memory, skills and subagents.** The agent stores knowledge per project, loads ready-made playbooks and dispatches subagents to work in parallel. Missions grouped in a folder keep their own memory context, so one client's findings never leak into another client's mission. Transcripts live in the workspace store, and the history follows you across projects.
- **⚡ Rate-limit-resilient AI calls.** Provider hiccups do not kill a mission. Retries follow the server's own `Retry-After` with exponential backoff across six attempts, an empty answer is retried like any other failure, and the transcript always tells the truth about what happened.
- **💬 A console built for reading.** Thinking panels sized for reading with their own scroll, tool calls that open with their live arguments, per-attempt retry status in the transcript, and honest end-of-turn states instead of a silent stop.
- **🖥️ Desktop behaviour that works.** Under KDE Wayland (and any XWayland session) the window claims input focus when clicked, so what you type lands in the suite and not in the terminal behind it, with Tab traversal, paste fallback and single-instance launch rounded in.

## The iterative method: two testers, one bench

Penetration testing is not one command that answers everything. It is **iteration**: act on the application, read what came back, adjust, act again. Open the menu, read the page, click the endpoint, inject the payload, read the response, mutate one header, try again. Each round is small, and each answer decides the next move. Real findings come from dozens of these rounds, not from a single shot. That is exactly why an agent that only "runs a scan" finds less than a tester who works the bench.

The Barf Suite agent works in precisely this way, **iteratively, on the same bench as you**:

- **While you test by hand, it iterates on its own path.** You hold a request in Intercept and drive the browser yourself. Meanwhile the agent is clicking through menus, opening and replaying flows, injecting commands and payloads into the parameters it finds, and reading every response before deciding the next move. Its next round starts where the last answer ended.
- **Your work feeds its loop, and its loop feeds yours.** You park a request in the Repeater and the agent picks it up mid-mission; it flags an odd response and you open the flow on the spot. Same proxy, same browser tabs, same project file. Two testers, one bench.
- **You steer the loop live.** At any round, type into the composer: the agent redirects or serves a side-task and keeps iterating. Nothing abandoned, everything narrated.

Why this matters while you test: coverage grows **in parallel** instead of queuing behind your hands. Every automated round is **transparent**: narrated one line between steps, permission-gated by risk, recorded in the Logger. And every discovery deepens instead of stopping at the surface, because the agent keeps iterating on the answer it just got. You are never out of the loop. You are the other half of it.

## What it is

Barf Suite is a desktop web-application penetration-testing suite that gathers the whole engagement into a single workspace: proxy history, the target site map, Repeater, Intruder, Decoder, Comparer, Sequencer, WebSocket, Organizer and more. Every tab one click away, everything inside the same project.

Under the hood, four pieces work together: the **OWASP ZAP** engine running headless on the loopback (crawler and active scan feed the Dashboard), an **external Chromium** driven over CDP, the shared browser where you and the agent operate the very same tabs, the suite's **native proxy** with a per-project CA holding the traffic on port 8080, and the **AI agent** operating the bench alongside you.

All of it lives in **one `.bsuite` file**: captured traffic, scope, issues, agent memory and the AI providers' keys. Test over, take the file with you. No mandatory cloud: providers are optional, and the agent runs 100% local with Ollama or LM Studio. The interface is **English by default**, with Portuguese a one-click choice in Settings; the agent answers in whatever language the conversation is written in.

## A tour

<div align="center">

**Welcome.** A `.bsuite` project keeps the whole test: traffic, scope, issues, memory and keys.

<a href="docs/images/shot-welcome.png"><img src="docs/images/shot-welcome.png" alt="Barf Suite welcome screen" width="92%"></a>

<br>

**The agent console.** Missions, playbooks and a chat that operates the suite with you. Every tool goes through the permission gate, and your messages steer the live turn.

<a href="docs/images/shot-agent.png"><img src="docs/images/shot-agent.png" alt="Agent console with playbooks and composer" width="92%"></a>

<br>

**Pluggable AI providers.** GLM, OpenAI, Anthropic, Together, Grok, DeepSeek, and any OpenAI-compatible endpoint for Ollama, LM Studio or whatever you run locally. The key stays in the project, masked, and never shows up in a log.

<a href="docs/images/shot-agent-settings.png"><img src="docs/images/shot-agent-settings.png" alt="Agent AI provider settings" width="92%"></a>

<br>

**Live dashboard.** Crawl and audit running in real time, findings by severity, the event log and the progress of every task.

<a href="docs/images/shot-dashboard.png"><img src="docs/images/shot-dashboard.png" alt="Dashboard with live audit tasks" width="92%"></a>

<br>

**Proxy and browser on the same bench.** Intercept holds the traffic of one tab while the agent drives any tab of the shared Chromium. You switch tabs, the agent follows.

<a href="docs/images/shot-browser.png"><img src="docs/images/shot-browser.png" alt="Proxy tab with the shared browser and Intercept in action" width="92%"></a>

</div>

## The agent

The agent is not a chat about the suite. It **is** the suite. The console exposes **49 tools** that read and drive the real application, organized in five groups:

| Group | What the agent does |
|---|---|
| **Traffic** | reads and filters history, opens flows, replays requests, arms and decides Intercept, flags evidence for the report |
| **Browser** | drives the shared Chromium: lists tabs, navigates, clicks, types, takes snapshots and screenshots, in any tab, following the operator |
| **Scans** | launches crawl + audit through the launcher, tracks tasks, reads issues and severities |
| **Whole suite** | Repeater (read and send), Intruder (configure and launch), Decoder, Sequencer, site map, scope, cookies, WebSocket frames, Organizer, Collaborator |
| **Memory** | saves and recalls knowledge per project, scoped by mission folder, loads skills, dispatches subagents |

**How a live steer works**, step by step:

1. The mission is running: the agent is enumerating an admin panel and narrating one line between steps.
2. You spot an interesting `GET /api/export` hit the history and type right into the composer: *"send that export call to Repeater with an admin cookie"*.
3. The agent serves it **as a side-task**: `repeater_send` lands the request in the Repeater tab, cites the flow id, and the enumeration resumes without missing a beat. Your message shows in the transcript with the chip *steered into the live turn*.
4. Had you said *"drop this, go look at the export endpoint"* instead, it would be a **redirect**: one line, new plan, keep moving. An interjection always outranks the original prompt.

<details>
<summary><b>Permission by risk: the three access modes</b></summary>

<br>

- **🛡️ Safe**. Nothing runs without your OK.
- **⚡ Operational**. Reads run freely, sensitive actions ask first.
- **💀 Full Access**, the skull mode. You hand over the wheel and the agent runs without stopping to ask.

Every tool carries a risk level; the agent's mode decides what asks for permission. How many tool calls the agent may chain in one turn is yours too, from 30 to 1000, set once for every new mission. The AI key is stored in the project and is **never** printed to a log, output or report.

</details>

## The bench

| Tab | What it does |
|---|---|
| **Dashboard** | live crawl + audit tasks, counters by severity, the event log |
| **Proxy** | Intercept with rules, HTTP history, breakpoints and replay of captured traffic |
| **Target** | live site map of the target: methods, parameters, statuses and MIME types |
| **Repeater** | iterate a request until you find the answer |
| **Intruder** | configurable attacks with payload sets and side-by-side results |
| **Scanner · Discover · Engagement** | active audit, content discovery and engagement management |
| **Collaborator** | OOB payloads for SSRF and blind vulnerabilities |
| **Decoder · Comparer · Sequencer** | data transforms, message diffing, randomness analysis |
| **WebSocket** | inspecting and sending frames |
| **Organizer** | the test's notebook: items, statuses and notes |
| **Logger** | the suite's complete diary: everything that happened, with timestamps |
| **Agent** | the agent console |

Scans run in tiers, Lightweight to Deep, or fully **Custom**, with control over crawl depth, attack strength and which inputs get tested. Scope keeps the noise out: add a host or path from the site map and scans crawl and attack only what is in scope; filters hide out-of-scope, not-found and static content everywhere. Every history in the suite, from the proxy and the Logger to Intruder results and Collaborator interactions, lists the **latest entry at the top**.

## Architecture

The window commands four pieces: proxy, browser, engine and agent. No cloud service you have not chosen:

```mermaid
flowchart LR
    op(("operator")) -- "steer mid-turn" --> ag
    op --- ui["🪟 Barf Suite<br><sub>Java Swing · dark · EN/pt-BR</sub>"]
    ui --- px["🛡️ Proxy :8080<br><sub>Intercept · project CA</sub>"]
    ui --- br["🌐 Shared Chromium<br><sub>CDP · every tab</sub>"]
    ui --- zp["⚙️ OWASP ZAP headless<br><sub>loopback · crawl + audit</sub>"]
    ui --- ag["💀 AI agent<br><sub>49 tools · memory · skills</sub>"]
    br -- "all traffic goes through the proxy" --> px
    ag -- "browser_tabs · acts on any tab" --> br
    ag -. "repeater_send · intruder_start · launch_scan" .-> zp
    ag -. "reads and drives the suite's tools" .-> ui
```

The whole project is **one `.bsuite` file**, traffic, scope, issues, memory and keys, that opens on any installation of the suite. Projects saved by earlier versions of the suite open as-is.

## Security and privacy

- **The AI provider key** lives in the project, masked in the settings, and is never printed to a log, an output or a report.
- **A regex cannot freeze the suite.** Filters, searches and rewrite rules run against attacker-shaped text, and a pattern that backtracks for practically forever gets a deadline instead of holding a thread. The suite says so in the alerts and keeps moving.
- **Cookie scope follows the Public Suffix List.** A host cannot plant a cookie that every other site on the same public suffix would read, and a cookie with no Domain stays on the host that received it.
- **Project artifacts**, session transcripts, screenshots and the per-project CA, are written with owner-only file permissions.
- **Local-first by design.** No mandatory cloud, no account. Point the agent at Ollama or LM Studio and nothing leaves the machine. A cloud provider is your choice, made per project.
- **The Logger records everything** the suite and the engine request. Nothing happens behind your back.

## Getting started

**From code** (Linux, macOS or Git Bash on Windows):

```bash
git clone https://github.com/OffSec30/barf-suite.git
cd barf-suite
./build.sh     # compiles and builds dist/barfsuite.jar  (JDK 25+)
./run.sh       # opens the suite
```

**Portable package**, nothing to install, the runtime comes with it:

| Platform | Download |
|---|---|
| 🪟 Windows x64 | `barfsuite-windows-x64.zip` → `BarfSuite\BarfSuite.exe` (SmartScreen asks once) |
| 🐧 Linux | `barfsuite-x86_64.appimage` |
| 🍎 macOS (Apple Silicon) | `barfsuite-macos-arm64.dmg` |

1. grab the file for your system from the [releases page](https://github.com/OffSec30/barf-suite/releases) and open the launcher;
2. create a project, open the shared browser, arm Intercept on the Proxy tab (port 8080) and have the Dashboard audit the target.

> [!TIP]
> The shared browser is a Chromium the suite itself launches and orchestrates: traffic goes through the proxy, the project CA is already configured, and the agent attaches to the same browser you are using. Start a mission and steer it live whenever something interesting hits the history.

## Responsible use

> [!IMPORTANT]
> Barf Suite is an attack tool. **Use it only where you have explicit authorization.** The suite was designed for professional testing: the Logger records everything, the Organizer keeps the evidence in order and the final report documents what was done. Your AI key stays in the project, masked, and never shows up in logs.

## Credits and licence

- **Detection engine**: [OWASP ZAP](https://github.com/zaproxy/zaproxy) (Apache 2.0), running headless on the loopback; findings are mapped onto Barf Suite's own issue model.
- **Browser**: Chromium (BSD), orchestrated via CDP.
- **Banner, skull and icon**: the project's own drawings, details in [CREDITS.md](CREDITS.md).
- **Base project**: Barf Suite is a fork of [Open Suite](https://github.com/scottsturrock/open-suite) by Scott Sturrock, credited for the codebase as it stood at the fork (December 2026).
- **The remodel**: since the fork, Barf Suite was rebuilt 100% into its own product by the creator of [OffSec Blog](https://www.offsecblog.com/) (GitHub: OffSec30): the AI agent wired into the tools, the rebuilt interface, the portable packaging and the hardening.
- **People**: everyone whose work landed is listed in [CONTRIBUTORS.md](CONTRIBUTORS.md).

Licensed under **GNU AGPL-3.0**, see [LICENSE](LICENSE).

---

<div align="center">

<img src="docs/images/mark.svg" alt="" width="64">

<sub><b>Barf Suite</b> · proxy · AI agent · shared browser · <b>under your control</b></sub>

</div>
