# Security policy

## Supported versions

Security fixes go into the latest release of Canarealm. Upgrade to it before you report a problem, if
you can.

## Reporting a vulnerability

Please do not open a public issue, pull request or discussion for a security problem. Report it
privately through GitHub's private vulnerability reporting of the community repository. This covers the
free source and the official image, including its Pro features:

https://github.com/iamtechavi/canarealm-community/security/advisories/new

Please include:

- the Canarealm version (it is in the startup log and at the bottom of every page of the web interface)
  and the Keycloak version;
- what you did, what happened and what you expected;
- your configuration without any secrets.

We will confirm that we received the report, keep you informed while we work on it, and credit you in
the advisory if you want.

## More

What Canarealm reads and stores, the network connections it makes, and how to check the signature and
the SBOM of a release are in [docs/security.md](docs/security.md).
