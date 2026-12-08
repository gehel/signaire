# Debian package

## Why

A family, a school or a club wants Signaire on a small server of their own: a Raspberry Pi, or any Debian or Ubuntu
machine, serving the people of their network, with accounts, lists and exports. That is the web application, not the
[standalone application](standalone.md), which answers its own computer only. Today it takes Java 27, which neither
Debian nor Raspberry Pi OS (trixie: Java 21 and 25) has, PostgreSQL, a user, directories and a systemd unit, all by
hand. The goal: add Adoptium's repository, which has Java 27, then install one file with
`sudo apt install ./signaire_<version>_all.deb`, and have the service running and starting at boot. Installing the
next version updates it.

The smallest target is a **Raspberry Pi 3**:
- **64-bit only**: Raspberry Pi OS Lite (64-bit). Adoptium has no Java 27 for 32-bit ARM (`armhf`).
- **1 GB of memory**: the web application takes about 300 MB resident with a heap of 256 MB (measured on x86 with H2
  and no signs). PostgreSQL would add about 100 MB.
- **An 8 GB SD card**, with about 5 GB left after the system. Java takes 190 MB of it. Videos take about 1.3 MB per
  sign (100 MB for the 76 French signs of "religion"), so they don't fit for the whole lexicon. Images, or no media at
  all: media that isn't downloaded stays linked to SignSuisse ([bundles](bundles.md)), so videos still play.
- **Slow**: the application starts in 8 s on a laptop with 4 cores, and a Pi 3 is about ten times slower.

## Design

### The package

`signaire_<version>_all.deb`, one package for every architecture, built by Maven with
[jdeb](https://github.com/tcurdt/jdeb) in a new module, `signaire-debian`.

| Path | What |
|---|---|
| `/usr/share/signaire/app/` | the web jar extracted (`-Djarmode=tools extract`): `signaire-web.jar` and `lib/` |
| `/usr/lib/signaire/bin/signaire-server` | the launcher: Java 27, the JVM options, the AOT cache when there is one |
| `/usr/lib/signaire/bin/signaire-java` | prints the Java home Signaire runs on (below) |
| `/usr/lib/signaire/bin/signaire-aot` | writes the AOT cache (below); `signaire-aot check` says whether it's up to date |
| `/usr/lib/systemd/system/signaire.service` | the service |
| `/usr/lib/sysusers.d/signaire.conf` | the `signaire` system user |
| `/etc/signaire/application.properties` | conffile: this server's settings, commented |
| `/etc/default/signaire` | conffile: `JAVA_HOME` and the JVM options (`JAVA_OPTS`) |
| `/usr/share/doc/signaire/` | `copyright`, `README.Debian`, `changelog.gz` (naming the commit) |
| `/usr/share/lintian/overrides/signaire` | what lintian can't know (below) |

The control file:
- `Depends: temurin-27-jre | java27-runtime-headless, systemd` (`deb-systemd-helper` is in `init-system-helpers`,
  which is essential).
- The version is the Maven version. A snapshot's version ends with the time of its commit, in UTC: `1.0~20261208103846`.
  The build computes it with `git`, so each commit of main upgrades the one before, and the release (`1.0`) upgrades
  its snapshots.
- The package is reproducible: jdeb takes its dates from `project.build.outputTimestamp`, the version and the
  changelog come from the commit, and the AOT cache isn't in the package. Two builds of a commit give the same file.

### Java

- **Temurin from Adoptium's repository** is the first choice of the dependency: it's what apt installs when no Java 27
  is there. Adoptium has `temurin-27-jre` for Debian trixie and bookworm, on `amd64` and `arm64`. Any package that
  provides `java27-runtime-headless` also satisfies the dependency, which includes later Javas (Temurin 28 provides
  it) and another vendor's.
- **The user adds Adoptium's repository** before installing, as `README.Debian` and the README show: its key, checked
  against the fingerprint `3B04 D753 C905 0D9A 5D34 3F39 843C 48A5 65F8 F04B`, and a `.sources` file. The package
  doesn't add the repository itself.
- **The launcher's Java** is the `JAVA_HOME` of `/etc/default/signaire` when it's set. Otherwise it's the newest
  runtime of `/usr/lib/jvm` whose `release` file says Java 27 or later. It doesn't use the `java` of the `PATH`,
  because the alternatives may point to an older Java installed alongside.
- **Updates of Java** come with the system's (`apt upgrade`), not with Signaire's releases.
- **A dpkg trigger** (`interest-noawait /usr/lib/jvm`): when a Java is installed or upgraded, `postinst triggered`
  makes the AOT cache again and restarts the service. The JVM ignores a cache made by another runtime, so a stale
  cache only costs a slower start.

### Directories

The unit points the existing `UserDirectories` at Debian's places: `XDG_DATA_HOME=/var/lib`,
`XDG_STATE_HOME=/var/lib`, `XDG_CACHE_HOME=/var/cache` and `XDG_CONFIG_HOME=/etc`. systemd creates the directories,
owned by `signaire` (`StateDirectory=signaire`, `CacheDirectory=signaire`).

| Directory | Holds |
|---|---|
| `/var/lib/signaire/bundles` | bundles |
| `/var/lib/signaire/index` | the Lucene index |
| `/var/lib/signaire/database` | the H2 database: accounts and lists |
| `/var/cache/signaire/media` | the media cache |
| `/var/cache/signaire/signaire.aot` | the AOT cache |
| `/etc/signaire/application.properties` | settings, read the same way as a user's file on a desktop |

### Settings

- **H2 by default**: a new `h2` profile of the web application holds the H2 datasource that is in
  `application-standalone.properties` today. The standalone profile includes it through a profile group, so there is
  one copy of the URL and its mode.
- **The conffile** (`/etc/signaire/application.properties`):
  - `spring.profiles.active=h2`;
  - `server.port=8080`, on every address;
  - `signaire.accounts.admins=`, empty: fill it in before registering;
  - commented examples: `signaire.signsuisse.contact` with its privacy note, PostgreSQL (`spring.datasource.*`, which
    win over the profile because the file is outside the jar), and OpenID Connect.
- **JVM options** (`/etc/default/signaire`): `-XX:MaxRAMPercentage=40`, about 360 MB of heap on a Pi 3. On a machine
  with less than 2 GB of memory, the JVM picks the serial collector by itself. `--enable-native-access=ALL-UNNAMED`
  (Lucene) is in the launcher, not the file.

### The service

`signaire.service`:
- `User=signaire`, `ExecStart=/usr/lib/signaire/bin/signaire-server`, `EnvironmentFile=-/etc/default/signaire`.
- Logs go to the journal (`journalctl -u signaire`), with no log file, so the SD card gets fewer writes.
- `Type=exec`, so a slow start can't time out, and `Restart=on-failure`. Bundles load in the background after the
  start.
- Hardening:
  - `ProtectSystem=strict`, `ProtectHome=yes`, `PrivateTmp=yes`, `PrivateDevices=yes`, `NoNewPrivileges=yes`,
    `ProtectKernelTunables=yes`, `ProtectControlGroups=yes`;
  - the only writable directories are its own;
  - no `MemoryDenyWriteExecute`: the JIT writes code.
- Port 8080 needs no privilege. `README.Debian` shows the drop-in for port 80
  (`AmbientCapabilities=CAP_NET_BIND_SERVICE`).

### The AOT cache, made on the machine

`signaire-aot` makes the cache with the same training run as `ci/package-standalone.sh`: the launcher's Java, the
installed jars, empty directories in a temporary directory, `spring.context.exit=onRefresh`, run as `signaire`. It
runs in two steps (`-XX:AOTMode=record`, then `create`), because the one-step `-XX:AOTCacheOutput` starts a second
JVM before the first one exits, and a Pi with 1 GB shouldn't run two. If it fails, the installation still succeeds and
the launcher starts without the cache, only slower.

### Maintainer scripts

They're written by hand, because jdeb doesn't run debhelper, and do what debhelper would generate:
- `postinst configure`:
  - `systemd-sysusers signaire.conf`;
  - `signaire-aot`;
  - `deb-systemd-helper enable signaire.service`;
  - `deb-systemd-invoke restart signaire.service`, which does nothing in a chroot.
- `postinst triggered` (a Java changed): when `signaire-aot check` finds the cache stale, the service stops,
  `signaire-aot` makes the cache, and the service starts again if it was running.
- `prerm`: stops the service and deletes the AOT cache, before an upgrade too, so that a Pi never runs the training
  next to the service.
- `postrm purge`: deletes `/var/lib/signaire` and `/var/cache/signaire`, so accounts, lists and signs are gone.
  `apt remove` keeps them. The user stays, as is Debian's practice.

### Build and CI

- `signaire-debian` is part of every build: jdeb is plain Java and packs the jars in seconds, so the package comes
  with each build, like the jars.
- The `build` job of CI runs `DebianPackageIT` on `amd64` and uploads the `signaire-debian` artifact.
- A `debian-arm64` job runs only `DebianPackageIT` on `ubuntu-24.04-arm` (GitHub's ARM runners, free for public
  repositories), the way the `android` job runs only `AndroidIT`. The package is the same, but Java and the AOT cache
  are the Pi's.
- Releases attach the package to the GitHub release ([release.md](release.md)).

### Tests

`DebianPackageIT` (signaire-it) runs in a container of the runner's architecture, with systemd as its init
(privileged), so the unit, its hardening and the maintainer scripts run as on a Pi. Testcontainers builds the image
from a Dockerfile of the test, and Docker caches it:
- `debian:trixie`, by digest;
- systemd;
- Adoptium's repository, set up as `README.Debian` says, its key checked by its fingerprint;
- `temurin-27-jre` and `lintian`.

The checks:
- `apt-get install` succeeds; the service is enabled, runs as `signaire` on Adoptium's Java with the AOT cache and
  the options of `/etc/default/signaire`, and the home page answers on port 8080;
- an account registers in `/var/lib/signaire/database`, and the test signs (`DemoBundles`) copied into
  `/var/lib/signaire/bundles` become searchable after a restart, the account still there;
- a new Java fires the trigger and gets a new cache: the test touches the runtime's `lib/modules` and activates
  `/usr/lib/jvm` with `dpkg-trigger`, which needs no download;
- installing the package again, an upgrade for dpkg, keeps an edited conffile and the data;
- `lintian --fail-on warning` says nothing;
- `apt-get purge` leaves no file of the package.

The journal of the machine is kept in `signaire-it/target/it-debian/journal.log`.

`lintian`'s overrides: the class files of Java 27, which it doesn't know yet; the relative `Class-Path` of Spring
Boot's extracted layout (`lib/…`); the webjars, which hold CSS and JavaScript only; the changelog, compressed by
Java's gzip, whose header doesn't say `-9`.

### Documentation

- `README.Debian` in the package: Adoptium's repository, the first administrator, media on a small card, where the
  files are, backups, PostgreSQL, port 80.
- The README: installing on a Raspberry Pi or a Debian server.

## Decisions

- **The web application in server mode, not the standalone one**: the standalone application answers 127.0.0.1 only
  and makes every local request its single user. A Pi serves its network.
- **jdeb**: Maven runs it on any system, the package's files and scripts are sources of the module, and the build is
  reproducible. Rejected:
  - jpackage `--type deb`: it installs under `/opt` for a desktop application with its own runtime, offers services
    (`--launcher-as-service`) and maintainer scripts only through overridden templates, and needs dpkg and fakeroot
    on the build machine;
  - `dpkg-buildpackage` with debhelper: a second build system, and Debian's tools with a Java 27 that Debian doesn't
    have. Debian's own rules (libraries from Debian) can't be met anyway, because Spring Boot and its hundred
    libraries aren't in Debian.
- **A dependency on Java 27, Temurin from Adoptium's repository first**: one small package (about 90 MB) for every
  architecture, built on any machine, and Java's security updates arrive with the system's rather than with Signaire's
  releases. The cost is one repository to add before installing. Rejected:
  - a runtime in the package (jlink): a package per architecture, each built on its own architecture, and a Java
    updated only by Signaire's releases;
  - Debian's `openjdk-25`: the application is Java 27;
  - a package that adds Adoptium's repository itself, as some vendors' packages do: it would change the system's
    sources and trust a key without the user deciding it.
- **Tested on `amd64` and `arm64`**: the package is the same, but the Pi runs Adoptium's `arm64` Java and makes its
  AOT cache there.
- **The AOT cache made on the machine**: a cache must match the runtime, which apt upgrades on its own, the jars
  (paths, sizes, dates) and the processor. One made on the machine, again after each change of Java, always does.
  Rejected:
  - a cache in the package: it can't know which Java it will run on;
  - a cache made at the first start: a slow first start, with systemd's timeouts.

  The cost is a few minutes of `apt install` on a Pi.
- **H2 by default**: no second service on 1 GB and no password to choose, and it's the database the standalone
  application already uses. PostgreSQL is a setting away, for bigger servers.
- **Debian's directories through the XDG variables**: no new code, and `/etc/signaire/application.properties` is read
  as a user's file is everywhere else. Rejected: a `SIGNAIRE_*` variable per directory (five where four do, and the
  configuration file would need its own).
- **The journal rather than a log file**: fewer writes on an SD card, and `journalctl` rotates.
- **One name, `signaire`**, for the package, the service, the user and the directories. A package of the standalone
  application would be `signaire-desktop`.
- **The jars in `/usr/share/signaire`, the scripts in `/usr/lib/signaire`**: the jars don't depend on the
  architecture, which is what `/usr/share` holds, and lintian wants jars there.
- **The snapshot's version from its commit** rather than jdeb's `snapshotExpand`: with a reproducible build, jdeb takes
  the build's fixed date (1980), the same for every build, so a newer build of main wouldn't upgrade an older one.
- **No apt repository of our own yet**: packages come from CI and from releases, installed with `apt install ./…`. A
  signed repository, for `apt upgrade`, can come later.

## Open questions

- Startup time and memory on a real Pi 3: measure them, then adjust `MaxRAMPercentage`. On a laptop, the installation
  takes 28 s with the cache, and Signaire starts in 3 s with it.
- The first administrator is named in the conffile and registers like anyone else, so register before sharing the
  address. A first-run page like the standalone application's setup (the first account becomes the administrator)
  would suit servers too.
- Backups of the H2 database: copying `/var/lib/signaire/database` with the service stopped works. A timer with H2's
  `BACKUP` would work while it runs.
- Facing the internet: the package serves HTTP. It needs a proxy (Caddy) for HTTPS, and
  `server.forward-headers-strategy` (the unmerged `feature/deployment` branch).
- The command line in the package (`signaire`, run as the `signaire` user, sharing the index)? The administration
  pages already synchronize with SignSuisse.
- 32-bit Raspberry Pi OS (Pi 1, 2, Zero) isn't supported: Adoptium has no Java 27 for `armhf`.
- `temurin-27-jre` isn't headless: it brings a few X11 libraries along, harmless on a server.
