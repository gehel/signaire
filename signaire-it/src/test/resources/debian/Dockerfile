# A Debian with systemd as its init and Java 27 from Adoptium's repository, set up as README.Debian says: where
# DebianPackageIT installs the package. The architecture is the machine's (a Raspberry Pi's on ARM runners). Debian's
# images forbid starting services (policy-rc.d): a real system doesn't.
FROM debian:trixie@sha256:3cda3ca472ce45507a5109c6a3907093e24d9ae67d55954c9a07a45665dafba2

ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update \
    && apt-get install -y --no-install-recommends systemd systemd-sysv dbus ca-certificates wget gpg lintian \
    && wget -qO - https://packages.adoptium.net/artifactory/api/gpg/key/public \
        | gpg --dearmor > /etc/apt/keyrings/adoptium.gpg \
    && gpg --show-keys --with-colons /etc/apt/keyrings/adoptium.gpg \
        | grep -qx 'fpr:::::::::3B04D753C9050D9A5D343F39843C48A565F8F04B:' \
    && printf 'Types: deb\nURIs: https://packages.adoptium.net/artifactory/deb\nSuites: trixie\nComponents: main\nSigned-By: /etc/apt/keyrings/adoptium.gpg\n' \
        > /etc/apt/sources.list.d/adoptium.sources \
    && apt-get update \
    && apt-get install -y --no-install-recommends temurin-27-jre \
    && rm -rf /var/lib/apt/lists/* \
    && rm -f /usr/sbin/policy-rc.d

# systemd stops on SIGRTMIN+3
STOPSIGNAL SIGRTMIN+3
CMD ["/sbin/init"]
