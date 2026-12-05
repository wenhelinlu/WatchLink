package io.github.watchlink.update;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Locks the contract between the CI release job and the in-app updater.
 *
 * <p>These two live in different files — `.github/workflows/build.yml` publishes the assets and
 * {@link ReleaseUpdateModel} consumes them — so a rename on either side fails silently at runtime:
 * the app reports "no update" forever. The assertions below pin the exact strings that CI must
 * produce.</p>
 */
public class ReleaseContractTest {
    @Test public void updaterPointsAtThisFork() {
        assertEquals("wenhelinlu", ReleaseUpdateModel.GITHUB_OWNER);
        assertEquals("WatchLink", ReleaseUpdateModel.GITHUB_REPO);
        assertEquals("https://github.com/wenhelinlu/WatchLink", ReleaseUpdateModel.REPO_URL);
        assertEquals("https://api.github.com/repos/wenhelinlu/WatchLink/releases/latest",
                ReleaseUpdateModel.LATEST_API_URL);
    }

    /** CI publishes {@code WatchLink-<version>.apk}; the fallback list must contain exactly that. */
    @Test public void fallbackAssetNamesMatchWhatCiPublishes() {
        var names = ReleaseUpdateModel.fallbackApkNamesForTag("v1.2.3", "1.2.3");
        assertTrue(names.contains("WatchLink-1.2.3.apk"));
        assertTrue(names.contains("WatchLink-v1.2.3.apk"));

        // Both the bare version and the tag must resolve to a trusted download URL, because a
        // release may be published under either tag shape.
        String viaVersion = ReleaseUpdateModel.buildRawReleaseAssetUrl("v1.2.3", "WatchLink-1.2.3.apk");
        assertTrue(ReleaseUpdateModel.isTrustedReleaseAssetUrl(viaVersion));
        assertTrue(viaVersion.endsWith("/releases/download/v1.2.3/WatchLink-1.2.3.apk"));

        String viaTag = ReleaseUpdateModel.buildRawReleaseAssetUrl("v1.2.3", "WatchLink-v1.2.3.apk");
        assertTrue(ReleaseUpdateModel.isTrustedReleaseAssetUrl(viaTag));
    }

    /** The SHA256SUMS companion file is what makes an auto-install safe. */
    @Test public void sha256SumsAssetIsTrustedAndParsable() {
        String url = ReleaseUpdateModel.buildRawReleaseAssetUrl("v1.2.3", "SHA256SUMS");
        assertTrue(ReleaseUpdateModel.isTrustedReleaseAssetUrl(url));

        String digest = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String sums = digest + "  WatchLink-1.2.3.apk\n";
        assertEquals(digest, ReleaseUpdateModel.parseSha256ForFile(sums, "WatchLink-1.2.3.apk"));
        assertNull("a digest for another asset must never be reused",
                ReleaseUpdateModel.parseSha256ForFile(sums, "HyperWatchLink-1.2.3.apk"));
    }

    /** A tag carrying a leading v must still be recognised as newer than the running version. */
    @Test public void taggedReleasesAreRecognisedAsNewer() {
        assertTrue(ReleaseUpdateModel.isNewer("1.2.3", "1.2.2"));
        assertTrue(ReleaseUpdateModel.isNewer("v1.2.3", "1.2.2"));
        assertFalse(ReleaseUpdateModel.isNewer("1.2.3", "1.2.3"));
        assertFalse(ReleaseUpdateModel.isNewer("1.0.0", "1.2.3"));
    }

    /** Assets from any other repository must be refused, so a fork cannot install upstream code. */
    @Test public void foreignReleaseUrlsAreRejected() {
        assertFalse(ReleaseUpdateModel.isTrustedReleaseAssetUrl(
                "https://github.com/maimaiguanfan/WatchLink/releases/download/v1.0.0/WatchLink-1.0.0.apk"));
        assertFalse(ReleaseUpdateModel.isTrustedReleaseAssetUrl(
                "https://evil.example.com/WatchLink-1.0.0.apk"));
        assertFalse(ReleaseUpdateModel.isTrustedReleaseAssetUrl(null));
    }
}
