# macOS release

`nix develop -c bb release` creates `release/cljn-cv-lab-macos-<arch>/cljn-cv-lab.app`
plus `release/cljn-cv-lab-macos-<arch>.zip`. The app includes the native libraries
in `Contents/Frameworks`, Cocoa and style plugins in `Contents/PlugIns`, and
Qt configuration, model and face cascade in `Contents/Resources`. Only the
YouTube source needs an external `yt-dlp` accessible to the app.

The default signature is ad hoc. Test a browser download on a clean Mac:
unzip, move the app to Applications and open it in Finder. If blocked and you
trust the build, use **System Settings → Privacy & Security → Open Anyway**
for the app. A single exception isn't guaranteed. Camera consent is separate.

For public distribution use Developer ID Application signing and Apple
notarization. With the signing certificate installed and an existing notarytool
Keychain profile, run on macOS (replace the identity and profile):

```sh
export CVLAB_RELEASE_SIGN_IDENTITY='Developer ID Application: NAME (TEAMID)'
nix develop -c bb release
base="release/cljn-cv-lab-macos-$(uname -m)"
app="$base/cljn-cv-lab.app"
xcrun notarytool submit "$base.zip" --keychain-profile PROFILE --wait
# Only after status Accepted, staple and repackage for GitHub:
xcrun stapler staple "$app" && spctl --assess --type execute -vv "$app" &&
  ditto -c -k --keepParent "$app" "$base-notarized.zip"
```

## Licenses

The project is [MPL-2.0](../LICENSE): when you share the app, tell recipients
where to get its source. The bundled libraries (Qt, OpenCV, FFmpeg and others)
and YOLOv4-tiny have their own licenses, which haven't been audited yet, and
`bb release` doesn't add their notices. Do both before publishing a build.
