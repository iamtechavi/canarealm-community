# Licensing

Canarealm is open core: an open-source part under the Apache License 2.0 and a closed, commercially
licensed Pro module. The boundary between the two is a module boundary that the build enforces: the
open modules never depend on the Pro module.

Copyright 2026 Techavi.

| What | Where | License |
|---|---|---|
| The free source: `canarealm-core`, `canarealm-app`, the build files, `build-logic/`, `docker/`, `deploy/`, `docs/` and scripts | [iamtechavi/canarealm-community](https://github.com/iamtechavi/canarealm-community) | Apache License 2.0, SPDX `Apache-2.0`, text in [canarealm-core/LICENSE](canarealm-core/LICENSE) and, in the community repository, in `LICENSE` at the top |
| The Pro module: token canary, Telegram, Slack, Microsoft Teams and PagerDuty alerts, Keycloak sign-in, nine more risk rules | closed source, not in the community repository | Canarealm Pro Commercial License |
| The official image `ghcr.io/iamtechavi/canarealm` | the free source plus the Pro module | both; the texts are in the image under `/licenses/` (`LICENSE-Apache-2.0.txt`, `LICENSE-Canarealm-Commercial.txt`) |

Every module folder has its own `LICENSE` file, and every Java source file starts with the SPDX
identifier of its module and the copyright line, for example:

```java
// SPDX-License-Identifier: Apache-2.0
// Copyright 2026 Techavi
```

Everything inside a module folder is under the `LICENSE` file of that folder. Files outside the module
folders that carry no notice of their own are under the Apache License 2.0.

## What this means

- **The community source** may be used, modified and redistributed under the terms of the Apache License
  2.0. A build from it contains only Apache-2.0 code: it has the free features and no Pro module.
- **The official image** contains the Pro module, so the Pro license also applies to that part. Without a
  license key the Pro features stay off. Running the unmodified official image while using only the free
  features is allowed, as is mirroring it unchanged into your own registry. Using the Pro features needs a
  valid paid Canarealm license key. The Pro part may not be extracted, modified or redistributed to third
  parties.

The [NOTICE](NOTICE) file must be kept with any redistribution of the Apache-2.0 parts, as required by
section 4 of the Apache License 2.0.

Third-party libraries used by Canarealm keep their own licenses. The web interface ships some
third-party files so that it works without an internet connection: htmx 2.0.11 (Zero-Clause BSD), the
Geist and Geist Mono 1.10.0 fonts (SIL Open Font License 1.1) and PrimeIcons 7.0.0 (MIT). They live with
their license texts in `canarealm-app/src/main/resources/static/assets/vendor/`, are listed in
[NOTICE](NOTICE), and are shown on the "Third-party licenses" page of the web interface.
