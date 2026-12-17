#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

repo=pixelkarma/PkLauncher
package=com.pixelkarma.pklauncher
die() { printf 'PkLauncher: %s\n' "$*" >&2; exit 1; }

version_code() {
    [[ $1 =~ ^(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})\.(0|[1-9][0-9]{0,2})$ ]] ||
        return 1
    local code=$((BASH_REMATCH[1] * 1000000 + BASH_REMATCH[2] * 1000 + BASH_REMATCH[3]))
    (( code > 0 )) || return 1
    printf '%s\n' "$code"
}

[[ $# -le 1 ]] || die "Usage: ./release.sh [--dry-run|--build-only|--bump-only]"
version=$(cat VERSION)
code=$(version_code "$version") || die "VERSION must use MAJOR.MINOR.PATCH (0–999 per part) and be above 0.0.0."
tag="v$version"
filename="PkLauncher-$version.apk"
output_dir="$PWD/build/release"

mode=${1:-}
case "$mode" in
    --bump-only)
        patch=${version##*.}
        (( patch < 999 )) || die "Increase the major or minor version in VERSION."
        printf '%s.%s\n' "${version%.*}" "$((patch + 1))" > VERSION
        printf 'Updated VERSION to %s\n' "$(cat VERSION)"
        exit 0 ;;
    --dry-run)
        printf 'Would test, build and sign %s (Android version code %s), then publish %s to %s.\n' \
            "$filename" "$code" "$tag" "$repo"
        printf 'Would then delete older stable GitHub releases and keep their Git tags.\n'
        exit 0 ;;
    --build-only|"") ;;
    *) die "Usage: ./release.sh [--dry-run|--build-only|--bump-only]" ;;
esac

check_tree() {
    [[ $(git branch --show-current) == main && $(git rev-parse HEAD) == "$commit" ]] ||
        die "Release from main without changing HEAD during the build."
    [[ -z $(git status --porcelain) ]] || die "Commit or stash changes before publishing."
    [[ $(git show "$commit:VERSION") == "$version" ]] || die "Commit VERSION before publishing."
}

prune_releases() {
    local latest releases previous previous_code
    latest=$(gh api "repos/$repo/releases/latest" --jq '
        select(.draft == false and .prerelease == false)
        | .tag_name as $tag
        | select(any(.assets[]; .state == "uploaded" and .name == ("PkLauncher-" + ($tag | ltrimstr("v")) + ".apk")))
        | .tag_name
    ') || die "Couldn't verify the latest GitHub release. No older releases were removed."
    [[ $latest == "$tag" ]] || die "Expected $tag to be the latest release with an APK. No older releases were removed."

    releases=$(gh api --paginate "repos/$repo/releases?per_page=100" \
        --jq '.[] | select(.draft == false and .prerelease == false) | .tag_name') ||
        die "Couldn't list older releases. Rerun from the same release commit to retry cleanup."
    while IFS= read -r previous; do
        [[ $previous == v* ]] || continue
        previous_code=$(version_code "${previous#v}") || continue
        (( previous_code < code )) || continue
        gh release delete "$previous" --repo "$repo" --yes ||
            die "Couldn't delete release $previous. Rerun from the same release commit to retry cleanup."
        printf 'Removed GitHub release %s\n' "$previous"
    done <<< "$releases"
}

if [[ -z $mode ]]; then
    commit=$(git rev-parse HEAD)
    check_tree
    remote=$(git remote get-url --push origin | tr '[:upper:]' '[:lower:]')
    case "$remote" in
        git@github.com:pixelkarma/pklauncher|git@github.com:pixelkarma/pklauncher.git|https://github.com/pixelkarma/pklauncher|https://github.com/pixelkarma/pklauncher.git|ssh://git@github.com/pixelkarma/pklauncher|ssh://git@github.com/pixelkarma/pklauncher.git) ;;
        *) die "Point origin at github.com/$repo." ;;
    esac
    command -v gh >/dev/null || die "Install the GitHub CLI."
    gh auth status --hostname github.com >/dev/null || die "Sign in with gh auth login."

    tags=$(git ls-remote --tags origin 'refs/tags/v*') || die "Couldn't read release tags from origin."
    while read -r object ref; do
        [[ -n $ref ]] || continue
        candidate=${ref#refs/tags/v}
        candidate=${candidate%\^\{\}}
        previous_code=$(version_code "$candidate") || continue
        (( previous_code <= code )) || die "VERSION must be newer than v$candidate."
        if (( previous_code == code )) && [[ $object != "$commit" ]]; then
            # Annotated tags advertise a separate peeled commit.
            grep -Fqx "$commit"$'\t'"refs/tags/$tag^{}" <<< "$tags" ||
                die "$tag already points to another commit. Bump VERSION."
        fi
    done <<< "$tags"
fi

if [[ -z ${JAVA_HOME:-} && -x /opt/homebrew/opt/openjdk@17/bin/java ]]; then
    export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
fi
if [[ -n ${JAVA_HOME:-} ]]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}}"
tools="$ANDROID_HOME/build-tools/35.0.0"
for tool in aapt apksigner zipalign; do
    [[ -x "$tools/$tool" ]] || die "Set ANDROID_HOME and install Android Build Tools 35.0.0."
done

keystore=${PKLAUNCHER_KEYSTORE:-}
password_file=${PKLAUNCHER_KEYSTORE_PASSWORD_FILE:-}
alias=${PKLAUNCHER_KEY_ALIAS:-pklauncher}
[[ -f $keystore && -s $password_file ]] ||
    die "Set PKLAUNCHER_KEYSTORE and PKLAUNCHER_KEYSTORE_PASSWORD_FILE to the release key and its password file."
signing_args=(--ks "$keystore" --ks-key-alias "$alias" --ks-pass "file:$password_file")
if [[ -n ${PKLAUNCHER_KEY_PASSWORD_FILE:-} ]]; then
    signing_args+=(--key-pass "file:$PKLAUNCHER_KEY_PASSWORD_FILE")
fi

verify_apk() {
    local apk=$1 badging
    "$tools/zipalign" -c -P 16 4 "$apk" || die "APK alignment check failed."
    "$tools/apksigner" verify "$apk" || die "APK signature check failed."
    badging=$("$tools/aapt" dump badging "$apk") || die "Couldn't read the APK manifest."
    [[ $badging == *"name='$package'"* && $badging == *"versionCode='$code'"* &&
        $badging == *"versionName='$version'"* && $badging != *application-debuggable* ]] ||
        die "APK package, version, or build type doesn't match the release."
}

./gradlew :app:testDebugUnitTest :app:assembleRelease
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
[[ -s $unsigned ]] || die "The release build did not produce an unsigned APK."
mkdir -p "$output_dir"
temp=$(mktemp -d "$output_dir/.release.XXXXXX")
trap 'rm -f "$temp/$filename" "$temp/output.apk" "$temp/existing.apk"; rmdir "$temp"' EXIT
"$tools/apksigner" sign "${signing_args[@]}" --v4-signing-enabled false --out "$temp/$filename" "$unsigned"
verify_apk "$temp/$filename"
asset="$output_dir/$filename"
cp "$temp/$filename" "$temp/output.apk"
mv "$temp/output.apk" "$asset"
printf 'Signed APK: %s\n' "$asset"
[[ $mode != --build-only ]] || exit 0

check_tree
# The tag must resolve to the same commit and VERSION used to build the APK.
remote_tag=$(git ls-remote origin "refs/tags/$tag" "refs/tags/$tag^{}")
if [[ -n $remote_tag ]]; then
    if ! grep -Fqx "$commit"$'\t'"refs/tags/$tag" <<< "$remote_tag" &&
       ! grep -Fqx "$commit"$'\t'"refs/tags/$tag^{}" <<< "$remote_tag"; then
        die "$tag already points to another commit. Bump VERSION."
    fi
    git push origin "$commit:refs/heads/main"
else
    git push --atomic origin "$commit:refs/heads/main" "$commit:refs/tags/$tag"
fi

status=$(gh release view "$tag" --repo "$repo" --json isDraft --jq .isDraft 2>/dev/null) || status=
case "$status" in
    false)
        printf 'Already published https://github.com/%s/releases/tag/%s\n' "$repo" "$tag"
        prune_releases
        exit 0 ;;
    "")
        gh release create "$tag" --repo "$repo" --verify-tag --draft \
            --title "PkLauncher $version" --generate-notes ;;
esac

apks=$(gh release view "$tag" --repo "$repo" --json assets \
    --jq '.assets[].name | select(ascii_downcase | endswith(".apk"))')
case "$apks" in
    "")
        gh release upload "$tag" "$temp/$filename" --repo "$repo" ;;
    "$filename")
        # An interrupted upload can leave a complete APK in the draft.
        gh release download "$tag" --repo "$repo" --pattern "$filename" --output "$temp/existing.apk"
        verify_apk "$temp/existing.apk"
        signer() {
            "$tools/apksigner" verify --print-certs "$1" | grep 'certificate SHA-256 digest:'
        }
        draft_signer=$(signer "$temp/existing.apk")
        local_signer=$(signer "$temp/$filename")
        [[ $draft_signer == "$local_signer" ]] || die "The draft APK uses a different signing key." ;;
    *) die "The draft contains unexpected APK assets. Review it on GitHub." ;;
esac

gh release edit "$tag" --repo "$repo" --draft=false --latest
prune_releases
