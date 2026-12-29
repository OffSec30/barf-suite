# IPs, ports and services — web infrastructure discovery and assessment

Real red team context: an IP is rarely just "one site". Lab hosts and corporate servers expose apps
on varied ports. Every IP:port tested MUST be in the authorized scope (get_scope).

## HTTP ports to enumerate (in order of likelihood)
- 80, 443 — standard.
- 8080, 8000, 8443, 8888 — Tomcat/Jetty/dev servers.
- 3000, 5000, 5001 — Node/Rails/Flask dev.
- 7001, 7002 — WebLogic.
- 9090, 9091 — OpenFire, Prometheus, consoles.
- 81, 88, 8899, 1337, 8880, 10000 — common alternatives.
- 8081, 8082, 8083 — secondary instances.
- 15672 (RabbitMQ mgmt), 5601 (Kibana), 9200/9300 (Elasticsearch), 27017 (MongoDB wire protocol),
  6379 (Redis), 2375/2376 (Docker API).

## How to test with the suite
1. browser_navigate `http://IP:port/` — the port in the URL is preserved (normalizeUrl does not force
   https when the port is explicit; a bare host assumes http). Every navigation generates a captured
   flow.
2. replay_request GET with `Host: IP:port` to probe without a browser (faster for listing ports).
3. get_flow reads headers/title: X-Jenkins, Tomcat manager redirect, "Kibana", "Grafana", "Docker
   API", phpMyAdmin, "Welcome to nginx" with a directory listing.
4. Intruder to dichotomize ports (port payload, 1 request each, status != 0 = something responded).

## High-value services/panels (VALIDATE without destroying)
- Jenkins /script (Groovy console) — do not execute code; presence + access = critical
  flag_flow.
- Tomcat /manager/html with default creds (tomcat/tomcat) — only if the operator authorizes the
  creds.
- Docker API on 2375: GET /version without auth = critical flag_flow (do not start containers).
- Elasticsearch 9200: GET /_cat/indices = exposed data.
- Kibana 5601 without login = finding.
- phpMyAdmin/adminer open = high flag_flow.
- Spring Boot /actuator/env, /actuator/heapdump = secrets in memory.

## Classic files at any root
/robots.txt, /.git/HEAD (exposed repo), /.env (secrets), /backup.zip|.sql|.tar.gz, /server-status
(Apache), /.DS_Store, /composer.json, /package.json (vulnerable dependencies), /sitemap.xml,
/crossdomain.xml, /WEB-INF/web.xml (Tomcat via traversal).

## Proof and governance
- Every open port + service + version = exposure finding (at minimum, severity by risk).
- Non-HTTP service banner (SSH/RDP/database): IDENTIFY it (exposed version) and report; brute force
  and infrastructure exploits only under the operator's explicit command.
- Upon finding a vulnerable app on a port, follow the proper playbook (web-app-pentest, rest-api-deep)
  using http://IP:port as the origin — the scope guard covers the entire host:port.
