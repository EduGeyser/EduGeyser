#!/usr/bin/env bash
# Drafts the release of one master build on GitHub and Codeberg with the same tag, notes and jars.
# Run by .github/workflows/release.yml when a release is requested. Both stay drafts: edit the
# notes on GitHub, then the Publish release workflow (.github/scripts/publish-release.sh)
# publishes both. A rerun keeps a complete GitHub draft, edited notes included, and replaces one
# whose uploads did not finish. It always renews Codeberg's draft.
set -euo pipefail

: "${SHA:?}" "${BRANCH:?}" "${JARS:?}" "${GH_TOKEN:?}" "${GITHUB_REPOSITORY:?}" "${CODEBERG_REPO:?}"
PLATFORMS=(BungeeCord Fabric NeoForge Spigot Standalone Velocity ViaProxy)
CODEBERG_API="https://codeberg.org/api/v1/repos/$CODEBERG_REPO"

fail() {
    echo "::error::$*"
    exit 1
}

# DRY_RUN=1 checks the jars and prints the tag and notes, and stops before changing anything.
# Only a dry run may take the build of another branch.
if [ "${DRY_RUN:-}" != 1 ]; then
    [ "$BRANCH" = master ] || fail "Releases are made from master, not $BRANCH"
    [ -n "${CODEBERG_TOKEN:-}" ] || fail "The CODEBERG_RELEASE_TOKEN secret is not set, so the release cannot reach Codeberg"
fi

# Prints the response body and fails on any HTTP error
codeberg() {
    local method=$1 path=$2
    shift 2
    curl -sS --fail-with-body -X "$method" -H "Authorization: token $CODEBERG_TOKEN" "$@" "$CODEBERG_API$path"
}

codeberg_status() {
    curl -sS -o /dev/null -w '%{http_code}' -H "Authorization: token $CODEBERG_TOKEN" "$CODEBERG_API$1"
}

# --- The jars must come from this commit, carry no build number and hold what EduGeyser needs ---

prop() {
    sed -n "s/^$1=//p" <<<"$props" | tr -d '\r'
}

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# Lists the entries of the jars nested in a jar, where Fabric and NeoForge keep libraries. set -e
# doesn't reach into $(...), so each step returns its own failure.
nested_entries() {
    local jar=$1 listing=$2 inner
    for inner in $(grep '^META-INF/jars/.*\.jar$' <<<"$listing" || true); do
        unzip -p "$jar" "$inner" > "$work/nested.jar" || return
        unzip -Z1 "$work/nested.jar" || return
    done
}

# Prints the prefix the current jar relocates a library under, or nothing if it doesn't. Core's
# class $1 names the library's class $2, and class files hold such names as plain text. The prefix
# must start with a common top-level package, since the byte before each name can be a letter.
relocation() {
    local named
    named=$(unzip -p "$jar" "$1" | grep -aoE "((org|io|com|net)/[A-Za-z0-9_/]*)?$2" | sed -n 1p) || return
    [ -n "$named" ] || return
    echo "${named%"$2"}"
}

webrtc_natives=(
    libwebrtc-java-linux-aarch32.so
    libwebrtc-java-linux-aarch64.so
    libwebrtc-java-linux-x86_64.so
    libwebrtc-java-macos-aarch64.dylib
    libwebrtc-java-macos-x86_64.dylib
    webrtc-java-windows-aarch64.dll
    webrtc-java-windows-x86_64.dll
)

missing=()
for platform in "${PLATFORMS[@]}"; do
    jar="$JARS/EduGeyser-$platform.jar"
    [ -f "$jar" ] || fail "The build has no $(basename "$jar")"
    props=$(unzip -p "$jar" git.properties) || fail "$jar has no git.properties"
    [ "$(prop git.commit.id)" = "$SHA" ] || fail "$jar was built from $(prop git.commit.id), not $SHA"
    [ "$(prop git.branch)" = "$BRANCH" ] || fail "$jar was built from branch $(prop git.branch), not $BRANCH"
    # GeyserMC's news targets its own build numbers; releases have always carried none
    [ "$(prop git.build.number)" = -1 ] || fail "$jar has build number $(prop git.build.number)"

    networkm=$(relocation org/geysermc/geyser/network/nethernet/NetherNetServer.class \
        io/github/sendablemetatype/netty/channel/nethernet/NetherNetServerChannel) \
        || fail "Cannot find where $jar keeps NetworkM"
    protocol=$(relocation org/geysermc/geyser/network/bedrock/GameProtocol.class \
        org/cloudburstmc/protocol/bedrock/codec/BedrockCodec) \
        || fail "Cannot find where $jar keeps the protocol library"
    netty_channel="^${networkm}io/github/sendablemetatype/netty/channel"
    cloudburst="^${protocol}org/cloudburstmc/protocol"

    # What its platform loads the jar by, so a jar under another platform's name fails
    case $platform in
        BungeeCord) descriptor='^bungee\.yml$' ;;
        Fabric) descriptor='^fabric\.mod\.json$' ;;
        NeoForge) descriptor='^META-INF/neoforge\.mods\.toml$' ;;
        Spigot) descriptor='^plugin\.yml$' ;;
        Standalone) descriptor='^org/geysermc/geyser/platform/standalone/GeyserStandaloneBootstrap\.class$' ;;
        Velocity) descriptor='^velocity-plugin\.json$' ;;
        ViaProxy) descriptor='^viaproxy\.yml$' ;;
    esac

    # What the jar needs, as regular expressions. NetherNet and NXS must sit in the jar itself next
    # to webrtc-java, because NeoForge loads nested jars in a layer that can't see the mod's own
    # classes.
    in_jar=(
        "$descriptor"
        '^languages/texts/en_US\.properties$'
        '^mappings/[^/]+\.nbt$'
        "$netty_channel/nethernet/NetherNetServerChannel\.class$"
        "$netty_channel/nethernet/nxs/ProviderClient\.class$"
        '^io/github/sendablemetatype/webrtc/RTCPeerConnection\.class$'
    )
    # These may also come from a nested jar
    anywhere=(
        "$netty_channel/TransportDisconnectReason\.class$"
        '^org/bouncycastle/jce/provider/BouncyCastleProvider\.class$'
        '^org/bouncycastle/cert/X509v3CertificateBuilder\.class$'
        '^org/jose4j/jws/JsonWebSignature\.class$'
        '^org/shredzone/acme4j/Session\.class$'
        "$cloudburst/common/PacketSignal\.class$"
        "$cloudburst/bedrock/codec/v[0-9]+/Bedrock_v[0-9]+\.class$"
        # The Education fork's codec and connection modules, which upstream's lack
        "$cloudburst/bedrock/codec/v[0-9]+/serializer/EducationStartGameSerializer_v[0-9]+\.class$"
        "$cloudburst/bedrock/util/EducationTokenValidationResult\.class$"
    )
    # The proxy platforms take all of Netty from the proxy, and Fabric and NeoForge take its HTTP
    # codec from Minecraft
    case $platform in
        BungeeCord | Velocity | ViaProxy) ;;
        Fabric | NeoForge) anywhere+=('^io/netty/handler/codec/haproxy/HAProxyMessageDecoder\.class$') ;;
        *) anywhere+=('^io/netty/handler/codec/haproxy/HAProxyMessageDecoder\.class$'
            '^io/netty/handler/codec/http/HttpServerCodec\.class$') ;;
    esac

    entries=$(unzip -Z1 "$jar") || fail "Cannot list the entries of $jar"
    nested=$(nested_entries "$jar" "$entries") || fail "Cannot list the jars nested in $jar"
    for pattern in "${in_jar[@]}"; do
        grep -Eq -- "$pattern" <<<"$entries" \
            || missing+=("$(basename "$jar") has no entry matching $pattern in the jar itself")
    done
    # webrtc-java loads its natives from the jar root
    for native in "${webrtc_natives[@]}"; do
        grep -qxF -- "$native" <<<"$entries" || missing+=("$(basename "$jar") has no $native at its root")
    done
    for pattern in "${anywhere[@]}"; do
        grep -Eq -- "$pattern" <<<"$entries"$'\n'"$nested" \
            || missing+=("$(basename "$jar") has no entry matching $pattern, nested jars included")
    done
done
if [ ${#missing[@]} -gt 0 ]; then
    printf '::error::%s\n' "${missing[@]}"
    exit 1
fi

# --- Version: the next patch on the line in .github/edugeyser-release.properties ---

line=$(sed -n 's/^version=//p' .github/edugeyser-release.properties | tr -d '\r[:space:]')
[[ "$line" =~ ^[0-9]+\.[0-9]+$ ]] || fail ".github/edugeyser-release.properties must hold version=MAJOR.MINOR, not '$line'"

# id, tag, target commit and draft state of every GitHub release, drafts included
github_releases=$(gh api "repos/$GITHUB_REPOSITORY/releases" --paginate \
    --jq '.[] | [.id, .tag_name, .target_commitish, (.draft | tostring)] | @tsv')

# A tag on this commit, or a draft for it, means an earlier run already took a version
tag=$(git tag --points-at "$SHA" --list 'v*-edu' | head -n 1)
if [ -z "$tag" ]; then
    tag=$(awk -F'\t' -v sha="$SHA" '$3 == sha && $4 == "true" { print $2; exit }' <<<"$github_releases")
fi
if [ -z "$tag" ]; then
    last=$( { git tag --list "v$line.*-edu"; cut -f2 <<<"$github_releases"; } \
        | sed -n "s/^v${line//./\\.}\.\([0-9][0-9]*\)-edu$/\1/p" | sort -n | tail -n 1)
    tag="v$line.$(( ${last:--1} + 1 ))-edu"
fi
echo "Releasing $SHA as $tag"

# --- Notes: every commit since the previous release, with its author ---

# The list is collapsed, so the notes written above it on the draft and the downloads below stay in view
previous=$(git describe --tags --abbrev=0 --match 'v*-edu' "$SHA^" 2>/dev/null || true)
{
    if [ -n "$previous" ]; then
        count=$(git rev-list --count "$previous..$SHA")
        [ "$count" = 1 ] && commits="1 commit" || commits="$count commits"
        echo "<details>"
        echo "<summary>Changes since $previous ($commits)</summary>"
        echo
        git log --reverse --abbrev=9 --format='- %h %s (%an)' "$previous..$SHA"
        echo
        echo "</details>"
        echo
    fi
} > notes.md

if [ "${DRY_RUN:-}" = 1 ]; then
    echo "Dry run, nothing released. Notes:"
    cat notes.md
    exit 0
fi

# --- Codeberg must accept the token before anything is created ---

access=$(curl -sS -o codeberg-repo.json -w '%{http_code}' -H "Authorization: token $CODEBERG_TOKEN" "$CODEBERG_API")
[ "$access" = 200 ] || fail "Codeberg answered HTTP $access for $CODEBERG_REPO. Check the CODEBERG_RELEASE_TOKEN secret."
[ "$(jq -r '.permissions.push' codeberg-repo.json)" = true ] || fail "The CODEBERG_RELEASE_TOKEN secret cannot write to $CODEBERG_REPO"
[ "$(jq -r '.has_releases' codeberg-repo.json)" = true ] || fail "Releases are turned off in $CODEBERG_REPO's settings"
rm -f codeberg-repo.json

# --- GitHub: a draft with all jars ---

required_assets=$(for platform in "${PLATFORMS[@]}"; do echo "EduGeyser-$platform.jar"; done | sort)

# Prints the jars that the asset names on stdin lack; other assets may be there too
missing_assets() {
    comm -23 <(echo "$required_assets") <(sort -u)
}

# Name and SHA-256 of each jar of this build, in the form GitHub lists its assets in
jar_digests=$(for platform in "${PLATFORMS[@]}"; do
    printf 'EduGeyser-%s.jar\tsha256:%s\n' "$platform" \
        "$(sha256sum < "$JARS/EduGeyser-$platform.jar" | cut -d' ' -f1)"
done | sort)

# Prints the jars of this build that the assets on stdin (name and digest) don't match
changed_assets() {
    comm -23 <(echo "$jar_digests") <(sort -u) | cut -f1
}

github_id=""
while IFS=$'\t' read -r id release_tag _ draft; do
    [ "$release_tag" = "$tag" ] || continue
    if [ "$draft" = false ]; then
        echo "$tag is already published, nothing to draft"
        exit 0
    fi
    # Inside this loop, nothing may read stdin: it holds the release list
    assets=$(gh api "repos/$GITHUB_REPOSITORY/releases/$id" \
        --jq '.assets[] | select(.state == "uploaded") | [.name, .digest] | @tsv' </dev/null)
    if [ -n "$(cut -f1 <<<"$assets" | missing_assets)" ]; then
        # Left by a run that failed before its uploads finished
        gh api -X DELETE "repos/$GITHUB_REPOSITORY/releases/$id" </dev/null >/dev/null
        continue
    fi
    # Two builds of one commit can differ, and Codeberg must get the jars GitHub has
    changed=$(changed_assets <<<"$assets")
    [ -z "$changed" ] || fail "GitHub's draft $tag holds another build's $(echo $changed)." \
        "To release this build instead, delete the draft on GitHub and Codeberg and run Release again."
    github_id=$id
done <<<"$github_releases"

if [ -z "$github_id" ]; then
    gh release create "$tag" "$JARS"/EduGeyser-*.jar --draft --target "$SHA" --title "$tag" --notes-file notes.md
    github_id=$(gh api "repos/$GITHUB_REPOSITORY/releases" --paginate \
        --jq ".[] | select(.tag_name == \"$tag\" and .draft) | .id" | head -n 1)
    [ -n "$github_id" ] || fail "Cannot find the GitHub draft for $tag"
fi

# --- Codeberg: the same draft ---

# The commit reaches Codeberg with the mirror push, which can come a little later
for attempt in $(seq 1 40); do
    status=$(codeberg_status "/git/commits/$SHA")
    [ "$status" = 200 ] && break
    [ "$status" = 404 ] || fail "Codeberg answered HTTP $status when looking up $SHA"
    [ "$attempt" -eq 40 ] && fail "Codeberg still does not have $SHA after 20 minutes. Push master to Codeberg, then rerun this job."
    sleep 30
done

if [ "$(codeberg_status "/tags/$tag")" = 200 ]; then
    tagged=$(codeberg GET "/tags/$tag" | jq -r '.commit.sha')
    [ "$tagged" = "$SHA" ] || fail "Codeberg's tag $tag points at $tagged, not $SHA"
fi

codeberg_release=""
status=$(codeberg_status "/releases/tags/$tag")
case "$status" in
    200) codeberg_release=$(codeberg GET "/releases/tags/$tag") ;;
    404) ;;
    *) fail "Codeberg answered HTTP $status when looking up the release $tag" ;;
esac
# Codeberg's draft holds nothing of its own, so every run renews it from the jars GitHub's draft
# has. A published one means the Publish release workflow stopped between Codeberg and GitHub.
if [ -n "$codeberg_release" ] && [ "$(jq -r '.draft' <<<"$codeberg_release")" = true ]; then
    codeberg DELETE "/releases/$(jq -r '.id' <<<"$codeberg_release")" >/dev/null
    codeberg_release=""
fi

if [ -z "$codeberg_release" ]; then
    codeberg_id=$(codeberg POST /releases -H 'Content-Type: application/json' \
        -d "$(jq -n --arg tag "$tag" --arg sha "$SHA" --rawfile body notes.md \
            '{tag_name: $tag, target_commitish: $sha, name: $tag, body: $body, draft: true, prerelease: false}')" \
        | jq -r '.id')
    for jar in "$JARS"/EduGeyser-*.jar; do
        codeberg POST "/releases/$codeberg_id/assets?name=$(basename "$jar")" \
            -F "attachment=@$jar;type=application/java-archive" >/dev/null
    done
fi

echo "Drafted $tag on GitHub and Codeberg. Edit the notes on GitHub, then run the Publish release workflow with $tag."
