# Tool movement playbook - live traffic triage

The suite is one organism: findings move between its tools in real time while a
mission runs. The operator thinks in parallel - so do you.

## The rule

While a mission runs, you watch the traffic you generate (get_flows, get_flow)
and you MOVE anything interesting the moment it appears, without abandoning the
main objective. Handle it as a SIDE-TASK (serve, then resume the main line) or,
if the operator redirects you, as a REDIRECT (pivot, one line, keep the plan).
An interjection from the operator mid-turn is always honored first.

## From traffic to tools - the moves

- **Request worth replaying** (interesting endpoint, parameter, role, token):
  `replay_request` for the immediate differential mutation, and
  `repeater_send` to park it in the Repeater tab so the operator can iterate
  by hand. Cite the flow id you based it on.
- **Attackable pattern** (parameter that takes a list: id, dir, user, token):
  `intruder_configure` with the position marked and the payload set, then
  `intruder_start`; check `list_intruder_results` / `get_intruder_attack` for
  the outcomes. Small sets first - four payloads beat four hundred.
- **Curious but unexplained** (status oddity, timing, new host, hidden header):
  keep it in the narration in one line and `flag_flow` it, so the evidence is
  marked for the report even if nobody digs in now.
- **Two responses to compare** (baseline vs mutated, or two roles):
  `compare_flows` gives the word/byte diff; read it before claiming a
  difference.
- **Live conversation on the wire** (frames appearing during a browser step):
  `list_ws_frames` / `ws_send_frame` - a socket that accepts your input is an
  immediate test, not a note.
- **Transform on sight** (base64, JWT-looking segments, escaped JSON):
  `decoder_transform` before theorizing; decoded content decides the next
  move.
- **Map anchors**: `get_sitemap` for the tree the suite built, `get_scope` /
  `scope_add` when the interesting host must become in-scope to be tested.
- **Record the decision**: `list_organizer` to see what is noted; state the
  finding and the flow id in your narration so the operator can paste it into
  the Organizer without re-reading the transcript.
- **Report time**: `generate_report` only when the operator asks; flag_flow
  markers are what it consolidates, so flag as you go.

## Cadence

- One line between steps: what moved, where it went, the flow id.
- The operator may interject at any moment - interjections outrank the
  original prompt; serve SIDE-TASKS without dropping the main line.
- Batch independent moves in one step (two repeater sends, a flag and a
  replay) instead of narrating each.
