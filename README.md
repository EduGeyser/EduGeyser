<img src="https://edugeyser.org/img/site/geyser.webp" alt="EduGeyser" width="480"/>

[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

# EduGeyser

EduGeyser is a fork of [Geyser](https://github.com/GeyserMC/Geyser) that lets Minecraft Education players join Minecraft: Java Edition servers. Bedrock Edition players can join the same server at the same time.

> [!WARNING]
> EduGeyser is an independent fork of Geyser. It isn't made by GeyserMC and isn't affiliated with GeyserMC or Microsoft. Please don't ask GeyserMC for help with EduGeyser, because they can't help you. Ask on the [EduGeyser Discord](https://edugeyser.org/discord) instead.

Website and documentation: [edugeyser.org](https://edugeyser.org)

## Features

- Minecraft Education players from any organization can join with no per-tenant configuration, verified through Microsoft Education Services.
- Three [ways for Education players to connect](#education-connection-methods) (connection ID, join codes, and the Education server list), plus an optional tenant whitelist.
- Bedrock players can join from their Xbox friends list through the [MCXboxBroadcast](https://github.com/EduGeyser/MCXboxBroadcast) extension ([docs](https://edugeyser.org/wiki/other/mcxboxbroadcast)).
- Education player skins are shown to Java players through the [EduGeyser Signing Relay](https://github.com/EduGeyser/EduGeyser-Signing-Relay) ([docs](https://edugeyser.org/wiki/other/signing-relay)).
- [EduFloodgate](https://github.com/EduGeyser/EduFloodgate) gives Education players a Java identity on online-mode servers, and [EduFloodgate-Modded](https://github.com/EduGeyser/EduFloodgate-Modded) covers Fabric and NeoForge. See [Education Players](https://edugeyser.org/wiki/floodgate/education) for usernames and UUIDs.

## Ports and Signaling

Open and forward the Bedrock port (19132 by default) on both TCP and UDP. TCP carries HTTP signaling for direct connections and the Education server list, while UDP carries the game traffic. See [Port Forwarding](https://edugeyser.org/wiki/geyser/port-forwarding) for port setup.

For direct connections, EduGeyser serves HTTPS signaling automatically by obtaining a Let's Encrypt certificate for the server's IP (or using a certificate you provide). Without a valid certificate, players connect over plain HTTP signaling and see a trust prompt on their first join. See [HTTPS for NetherNet](https://edugeyser.org/wiki/geyser/nethernet-https) for certificate setup and signaling details.

External NXS signaling (`nxs` or `hybrid` mode) is also supported, but the default service doesn't accept Education players. A server for Education players should stay on `builtin` or `hybrid` if they join directly or from the Education server list. Behind a proxy or relay, EduGeyser can also read real client addresses from PROXY protocol or `X-Forwarded-For` headers.

## Education Connection Methods

EduGeyser includes built-in connection methods for Education players:

- **Connection ID**: a stable ID printed on startup that works across all tenants and needs no account.
- **Join codes**: per-tenant codes and share links created with `/edu joincode add` using any M365 Education account.
- **Server list**: lists the server in Minecraft Education's server browser. Requires Global Admin access to an M365 Education tenant.
- **Tenant whitelist**: optionally restricts which organizations may join. Off by default.

See [Connection Methods](https://edugeyser.org/wiki/geyser/connection-methods) on the website for setup, commands, and file locations.

## Supported Versions

| Edition   | Supported Versions                                                                                                                     |
|-----------|----------------------------------------------------------------------------------------------------------------------------------------|
| Education | 26.30 Preview, 26.32, 26.33, 26.33 Preview, 26.34                                                                                      |
| Bedrock   | 26.30, 26.31, 26.32, 26.33, 26.34, 26.40, 26.41, 26.42, 26.43, 26.44, 26.45, 26.50, 26.51, 26.52, 26.60, 26.61, 26.62, 26.63, 26.64, 26.65, 26.66, 26.70    |
| Java      | 26.3 (For older versions, [see this guide](https://edugeyser.org/wiki/geyser/supported-versions/))                                     |

## Platforms

EduGeyser builds for Standalone, Velocity, BungeeCord, Spigot, ViaProxy, Fabric, and NeoForge.

## Downloads

Get the latest jars from the [download page](https://edugeyser.org/download) or from [GitHub Releases](https://github.com/EduGeyser/EduGeyser/releases).

## Setting Up

- [Setup](https://edugeyser.org/wiki/geyser/setup)
- [Connection Methods](https://edugeyser.org/wiki/geyser/connection-methods)
- [Port Forwarding](https://edugeyser.org/wiki/geyser/port-forwarding)
- [HTTPS for NetherNet](https://edugeyser.org/wiki/geyser/nethernet-https)
- [EduFloodgate](https://edugeyser.org/wiki/floodgate/education)
- [Common Issues](https://edugeyser.org/wiki/geyser/common-issues) and [FAQ](https://edugeyser.org/wiki/geyser/faq)

The rest of the [wiki](https://edugeyser.org/wiki/) covers the Geyser features EduGeyser shares with upstream.

## Support

- Discord: https://edugeyser.org/discord
- Bug reports and feature requests: [GitHub Issues](https://github.com/EduGeyser/EduGeyser/issues)

## Related Repositories

| Repository | Purpose |
|------------|---------|
| [EduFloodgate](https://github.com/EduGeyser/EduFloodgate) | Floodgate fork for Minecraft Education support |
| [EduFloodgate-Modded](https://github.com/EduGeyser/EduFloodgate-Modded) | EduFloodgate for Fabric and NeoForge |
| [MCXboxBroadcast](https://github.com/EduGeyser/MCXboxBroadcast) | Xbox friends list broadcasting |
| [EduGeyser-Signing-Relay](https://github.com/EduGeyser/EduGeyser-Signing-Relay) | Skin signing service for Education player skins |
| [NetworkM](https://github.com/EduGeyser/NetworkM) | RakNet and NetherNet transports |
| [webrtc-java](https://github.com/EduGeyser/webrtc-java) | WebRTC binding used by the NetherNet transport |
| [education-edition-support](https://github.com/EduGeyser/education-edition-support) | Bedrock protocol library with the Minecraft Education codecs |
| [EduGeyserWebsite](https://github.com/EduGeyser/EduGeyserWebsite) | Source of edugeyser.org |
| [EduGeyser-Docs](https://codeberg.org/SendableMetatype/EduGeyser-Docs) | Early documentation of Minecraft Education systems, written while developing EduGeyser. Out of date and doesn't cover recent changes, but may be updated soon |

## NetherNet engines

The `bedrock.webrtc-engine` setting accepts `AUTO`, `LIBWEBRTC`, or `LIBDATACHANNEL`. The default prefers libwebrtc and uses libdatachannel on hosts where the preferred native cannot load. Setting an engine explicitly requires that provider. Linux musl and FreeBSD use libdatachannel in automatic mode.

NetworkM merged the fallback in [`b05e426`](https://github.com/EduGeyser/NetworkM/commit/b05e4260a0baa8c2e3acaa8e11d39764c52e145a). For a local macOS ARM64 build, check out that commit in the sibling NetworkM directory, run `git submodule update --init --recursive` and `native/stage-binding.sh macos-arm64` there, then build EduGeyser with `-PlocalNetworkM -PwebrtcNatives=macos-aarch64 -PdataChannelNatives=macos-arm64`. Use the corresponding classifiers on other hosts. The two classifier properties accept comma-separated lists. An empty list excludes that provider's natives. Without a libdatachannel classifier list, the build uses the binding's architecture-detect bundle.

## Compiling

1. Clone the repository.
2. Run `git submodule update --init --recursive` in the repository root. This downloads the submodules the build needs.
3. Build with JDK 27: `./gradlew build` (on Windows `gradlew build`).
4. The jars are in `bootstrap/<platform>/build/libs/EduGeyser-<Platform>.jar`. The Fabric and NeoForge jars are in `bootstrap/mod/<platform>/build/libs/`.

During review, `-PlocalNetworkM` uses the companion changes directly. To exercise ordinary Maven resolution, stage NetworkM locally from that commit with `NETWORK_PUBLISH_VERSION=2.1.0-libdatachannel.2 ./gradlew publishToMavenLocal` after staging the binding. This prerelease coordinate is reserved for these changes. CI review builds stage the pinned sources and package the runner’s Linux glibc x86-64 libdatachannel native in the `EduGeyser` artifact, as indicated in the workflow summary. Builds on master use the published dependencies and the full native bundle.

Two opt-in properties build against checkouts placed next to this one instead of the pinned versions:

- `-PlocalNetworkM` uses the sibling NetworkM checkout for every NetworkM module the build resolves. Set `-PnetworkMDir=/path/to/NetworkM` to use another checkout.
- `-PlocalProtocol` uses the sibling CloudburstProtocol checkout for the protocol modules. Set `-PprotocolDir=/path/to/CloudburstProtocol` to use another checkout.

They can be combined. Without them, builds use the pinned versions.

## Contributing

Contributions are welcome. Open an issue or a pull request on GitHub, or reach out on [Discord](https://edugeyser.org/discord).

## Credits

EduGeyser is a fork of [Geyser](https://github.com/GeyserMC/Geyser), an [Open Collaboration](https://opencollaboration.dev/) project.

Libraries used:

- [Adventure Text Library](https://github.com/KyoriPowered/adventure)
- [education-edition-support](https://github.com/EduGeyser/education-edition-support), a fork of the [CloudburstMC Bedrock Protocol Library](https://github.com/CloudburstMC/Protocol)
- [GeyserMC's Java Protocol Library](https://github.com/GeyserMC/MCProtocolLib)
- [NetworkM](https://github.com/EduGeyser/NetworkM), a fork of [CloudburstMC Network](https://github.com/CloudburstMC/Network)
- [webrtc-java](https://github.com/EduGeyser/webrtc-java), a fork of [devopvoid's webrtc-java](https://github.com/devopvoid/webrtc-java), optimized and slimmed down for data channel only usage
- [TerminalConsoleAppender](https://github.com/Minecrell/TerminalConsoleAppender)
- [Simple Logging Facade for Java (slf4j)](https://github.com/qos-ch/slf4j)

Prior work:

- [GeyserReversion](https://github.com/bundabrg/GeyserReversion) by [bundabrg](https://github.com/bundabrg), an earlier Geyser extension with Minecraft Education support
- [mcedu-docs](https://github.com/josef240/mcedu-docs) by [josef240](https://github.com/josef240), documentation of Minecraft Education's inner workings

EduGeyser is licensed under the [MIT License](LICENSE).
