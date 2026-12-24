# Contributing

Thank you for helping with Canarealm. Bug reports, questions and pull requests are welcome in the
[community repository](https://github.com/iamtechavi/canarealm-community).

## Before you start

- Open an issue first for a larger change, so that we can agree on the approach before you spend time
  on it.
- Report a security problem privately as described in [SECURITY.md](SECURITY.md), never in an issue.

## Building and testing

You need JDK 25 and Docker (for the integration tests and the lab). Run every command from the
repository root:

```bash
./gradlew check
```

This runs the unit and integration tests and the hygiene checks. Stop the Keycloak lab first
(`docker compose -f docker/keycloak/docker-compose.yml down -v`). How the build, the tests and the lab
work is in [docs/development.md](docs/development.md).

## Rules for changes

- Every Java file starts with its SPDX identifier and the copyright line (`checkSourceHeaders`).
- No comments in source, build, script, workflow or template files (`checkNoComments`); explanations go
  into `docs/`.
- Plain English in docs and messages.
- A change of behaviour comes with tests.
- A dependency change includes the updated checksums in `gradle/verification-metadata.xml` (see
  [docs/development.md](docs/development.md#dependencies)).

## Sign-off and license

Contributions are accepted under the Apache License 2.0 (section 5 of the license). Sign off every
commit with `git commit -s`. The `Signed-off-by` line certifies the
[Developer Certificate of Origin 1.1](https://developercertificate.org/): you wrote the change or have the
right to submit it under the project's license.

## How a change lands

This repository is exported from the maintainer's private build repository, which also holds the closed
Pro module. An accepted pull request is applied there with your authorship credited, and arrives here
with the next export commit; the pull request is then closed with a link to that commit. A change that
only makes sense together with the Pro module cannot be accepted here, but improvements to the extension
points of the application can (see
[docs/architecture.md](docs/architecture.md#editions-and-extension-points)).
