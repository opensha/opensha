package org.opensha.commons.data.siteData;

import org.apache.commons.io.FileUtils;
import org.apache.commons.io.IOUtils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Simply downloads site data from GitLab at a specified git repository, path, and tag.
 * This does not offer any guarantee against data corruption.
 * If a download fails, {@link #downloadSiteDataOrThrow()} throws an IOException with the cause.
 * Nothing about the failure is remembered: the next call tries again. Showing the failure to
 * the user is left to the GUI (see <code>SiteDataFailureDialog</code>).
 * <p>
 * If there is data at the specified download path, it is assumed to be up-to-date.
 * This is a reasonable assumption as a tagged version is not expected to change.
 * If there is a future need for data integrity validation and dynamic updates,
 * the GetFile framework should be considered on a fork of the repository with
 * the appropriate GetFile metadata and MD5 checksums.
 * </p>
 */
public abstract class AbstractGitLabDownloader {
    protected final Logger log = LoggerFactory.getLogger(getClass());
    private static final boolean D = false;

    protected final VersionResolver version;
    protected final Path outputDir;

    /**
     * Constructor collects data on which version to download and where to download to.
     * @param version Which version of the data to download from GitLab
     * @param outputDir Where the downloaded data will be stored.
     */
    public AbstractGitLabDownloader(VersionResolver version, Path outputDir) {
        this.version = version;
        this.outputDir = outputDir;
    }

    /**
     * Full GitLab URL to retrieve data from.
     * <p>
     * URL should follow the format for "Download Archive" that can be found on
     * the GitLab page for the data.
     * </p>
     */
    protected abstract String getDownloadURL();

    /**
     * The name of the archive we are downloading from GitLab.
     * This can match the name of the archive retrieved from GitLab if used in
     * the `getDownloadURL` implementation.
     */
    protected abstract String getArchiveName();


    /**
     * Name of directory to store extracted site data.
     * Must be unique for each type of data to retrieve.
     */
    protected abstract String getSiteDataEntry();

    /**
     * Extracts the downloaded zip archive
     * Extracted archive name is same as `getSiteDataEntry`
     * @return path to extracted archive
     * @throws IOException if the archive is missing or isn't a readable zip; nothing is left behind
     */
    private Path extractArchive() throws IOException {
        // Check if file exists or throw error
        Path archive = outputDir.resolve(getArchiveName());
        if (!Files.exists(archive))
            throw new IOException("Failed to extract archive " + archive + ". Does not exist.");
        Path target = outputDir.resolve(getSiteDataEntry());

        // Create target directory if it doesn't exist
        if (!Files.exists(target)) {
            Files.createDirectories(target);
        }

        // Extract the zip file
        IOException failure = null;
        try (ZipFile zipFile = new ZipFile(archive.toFile())) {
            Enumeration<? extends ZipEntry> entries = zipFile.entries();

            // The subdirectory we want to extract data from into `outputDir`
            String extractPrefix = findExtractionPrefix(zipFile);
            if (D) System.out.println("Extracting data from " + extractPrefix);

            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String entryPath = entry.getName();

                // Only process entries that are inside the site-data directory
                if (entryPath.startsWith(extractPrefix)) {
                    // Remove the prefix to get the relative path within site-data
                    String relativePath = entryPath.substring(extractPrefix.length());

                    Path entryFile = target.resolve(relativePath);

                    // Create parent directories if they don't exist
                    if (entry.isDirectory()) {
                        Files.createDirectories(entryFile);
                    } else {
                        // Create parent directories for the file
                        Files.createDirectories(entryFile.getParent());

                        // Extract the file
                        try (InputStream is = zipFile.getInputStream(entry);
                             OutputStream fos = Files.newOutputStream(entryFile)) {
                            IOUtils.copy(is, fos);
                        }
                    }
                }
                // Skip all other entries (like the top-level directory and anything outside site-data)
            }
        } catch (java.util.zip.ZipException e) {
            // e.g. an HTML challenge page served with HTTP 200 instead of the zip
            failure = new IOException("Invalid or corrupted zip file: " + archive.getFileName() + " - " + e.getMessage(), e);
        } catch (IOException e) {
            failure = new IOException("Failed to read zip file: " + archive.getFileName() + " - " + e.getMessage(), e);
        }

        // Delete the archive after extraction
        Files.delete(archive);
        if (failure != null) {
            // A partial target would be mistaken for cached data on the next run
            FileUtils.deleteDirectory(target.toFile());
            throw failure;
        }

        return target;
    }

    /**
     * Finds the appropriate extraction prefix by identifying the deepest directory
     * that contains all entries. This method looks for the point where multiple
     * directories appear and uses the common parent directory.
     * <br \>
     * This is necessary as we want to extract the site data from a zip file
     * regardless of how deeply nested it is.
     */
    private String findExtractionPrefix(ZipFile zipFile) {
        Enumeration<? extends ZipEntry> entries = zipFile.entries();
        String commonPrefix = null;

        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String entryPath = entry.getName();
            // Skip directories that are too shallow (like top-level directories)
            if (entryPath.split("/").length < 2) {
                continue;
            }
            if (commonPrefix == null) {
                commonPrefix = entryPath;
            } else {
                // Find the common prefix between current commonPrefix and entryPath
                commonPrefix = findCommonPrefix(commonPrefix, entryPath);
            }
        }
        // Ensure we have a valid prefix that ends with "/"
        if (commonPrefix != null && !commonPrefix.endsWith("/")) {
            // Find the last "/" and include everything up to that point
            int lastSlash = commonPrefix.lastIndexOf("/");
            if (lastSlash != -1) {
                commonPrefix = commonPrefix.substring(0, lastSlash + 1);
            }
        }

        return commonPrefix;
    }

    /**
     * Finds the common prefix between two paths
     */
    private String findCommonPrefix(String path1, String path2) {
        int minLength = Math.min(path1.length(), path2.length());
        int commonLength = 0;

        for (int i = 0; i < minLength; i++) {
            if (path1.charAt(i) == path2.charAt(i)) {
                commonLength++;
            } else {
                break;
            }
        }

        return path1.substring(0, commonLength);
    }

    /**
     * Attempts to download and extract the data for specified versions.
     * @return path to the extracted archive where data can be found, or null if the download
     * failed (the cause is logged). Use {@link #downloadSiteDataOrThrow()} to get the cause.
     */
    public Path downloadSiteData() {
        try {
            return downloadSiteDataOrThrow();
        } catch (IOException e) {
            log.error(e.getMessage(), e);
            return null;
        }
    }

    /**
     * Attempts to download and extract the data for specified versions.
     * @return path to the extracted archive where data can be found
     * @throws IOException if the data isn't cached and couldn't be downloaded or extracted.
     * Nothing is cached after a failure, so the next call tries again.
     */
    public Path downloadSiteDataOrThrow() throws IOException {
        // Simply returns the path if data was already downloaded.
        // Check for the extracted archive to determine if the data exists.
        Path target = outputDir.resolve(getSiteDataEntry());
        if (D) System.out.println("Check if data already exists at " + target);
        if (Files.exists(target)) {
            return target;
        }
        // Download the archive to the outputDir, then extract it and erase the archive.
        URL url;
        try {
            url = new URL(getDownloadURL());
        } catch (MalformedURLException e) {
            throw new RuntimeException(e);
        }
        System.out.println("Downloading data for " + version.getDisplayName() + " from " + url);
        // Create an HttpClient that follows redirects and keeps custom headers on each hop.
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)   // follow 3xx
                .connectTimeout(Duration.ofSeconds(30))
                .build();
        try {
            // Build the request with the required headers.
            //    - User‑Agent: anything non‑Java works for GitLab/CDN
            //    - Accept: */* (or application/zip) – must be present on *every*
            //                request, including redirects.
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(url.toURI())
                    .GET()
                    .header("User-Agent", "OpenSHA-Downloader/1.0 (https://github.com/opensha/opensha)")
                    .header("Accept", "*/*")
                    // The CDN sometimes rejects gzip encoding for binary files
                    .header("Accept-Encoding", "identity")
                    .timeout(Duration.ofSeconds(120))
                    .build();

            HttpResponse<Path> response = client.send(request,
                    HttpResponse.BodyHandlers.ofFile(outputDir.resolve(getArchiveName())));
            int code = response.statusCode();
            if (code < 200 || code >= 300) {
                Files.deleteIfExists(response.body());
                throw new IOException("HTTP " + code);
            }
            if (D) System.out.println("Done downloading to " + response.body()); // already saved by the handler
            return extractArchive();
        } catch (IOException | InterruptedException | java.net.URISyntaxException e) {
            if (e instanceof InterruptedException)
                Thread.currentThread().interrupt();
            throw new IOException("Failed to download data for " + version.getDisplayName() + " from "
                    + getDownloadURL() + ": " + describe(e), e);
        }
    }

    /** The cause in words a user can act on; some network exceptions have no message. */
    private static String describe(Exception e) {
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? e.getClass().getSimpleName() : msg;
    }

}
