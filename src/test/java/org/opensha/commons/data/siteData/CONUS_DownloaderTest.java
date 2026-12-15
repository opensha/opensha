package org.opensha.commons.data.siteData;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.commons.io.FileUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import org.opensha.commons.data.siteData.impl.CONUS_SiteDataProvider;
import org.opensha.commons.geo.Location;

import com.sun.net.httpserver.HttpServer;

/**
 * CONUS site data must download on first use (not construction), and a USGS GitLab outage
 * must surface as an IOException without poisoning the local cache. GitLab is mocked locally.
 */
public class CONUS_DownloaderTest {

	private static final Location LOC = new Location(34.0, -118.0);

	// static: read by newDownloader(), which runs inside the provider's super constructor
	private static Path cacheDir;
	private static String url;

	private HttpServer server;
	private final AtomicInteger requests = new AtomicInteger();
	private volatile int status;
	private volatile byte[] body;

	@BeforeClass
	public static void headless() {
		// the downloader shows a blocking error dialog when a display is available
		System.setProperty("java.awt.headless", "true");
	}

	@Before
	public void setUp() throws IOException {
		cacheDir = Files.createTempDirectory("conus-test");
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			requests.incrementAndGet();
			byte[] b = body;
			ex.sendResponseHeaders(status, b.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(b);
			}
		});
		server.start();
		url = "http://127.0.0.1:" + server.getAddress().getPort() + "/archive.zip";
	}

	@After
	public void tearDown() throws IOException {
		server.stop(0);
		AbstractGitLabDownloader.clearFailedDownloads();
		FileUtils.deleteDirectory(cacheDir.toFile());
	}

	private void serviceUp() throws IOException {
		status = 200;
		body = siteDataZip();
	}

	private void serviceDown() {
		status = 503;
		body = "Service Unavailable".getBytes(StandardCharsets.UTF_8);
	}

	private static CONUS_SiteDataProvider provider() throws IOException {
		return provider(SiteData.TYPE_DEPTH_TO_1_0);
	}

	private static CONUS_SiteDataProvider provider(String type) throws IOException {
		return new CONUS_SiteDataProvider(type) {
			@Override
			protected CONUS_Downloader newDownloader(CONUS_Versions version) {
				return new CONUS_Downloader(version, cacheDir) {
					@Override
					protected String getDownloadURL() {
						return url;
					}
				};
			}
		};
	}

	private static Path cachedData() {
		return cacheDir.resolve(CONUS_SiteDataProvider.VERSION_DEFAULT.name());
	}

	@Test
	public void serviceUpDownloadsOnFirstUseOnly() throws IOException {
		serviceUp();
		CONUS_SiteDataProvider prov = provider();
		assertEquals("constructing must not download", 0, requests.get());

		assertEquals(0.5, prov.getValue(LOC), 1e-9);
		assertEquals(1, requests.get());
		assertTrue(Files.isRegularFile(cachedData().resolve("test.csv")));

		prov.getValue(LOC);
		assertEquals(0.5, provider().getValue(LOC), 1e-9);
		assertEquals("cached data must be reused", 1, requests.get());
	}

	@Test
	public void serviceDownFailsOnUseNotConstruction() throws IOException {
		serviceDown();
		CONUS_SiteDataProvider prov = provider();
		assertEquals(0, requests.get());

		assertThrows(IOException.class, () -> prov.getValue(LOC));
		assertEquals(1, requests.get());
		assertFalse("failed download must not be cached", Files.exists(cachedData()));
		// OrderedSiteDataProviderList relies on this to skip a broken provider
		assertFalse(prov.hasDataForLocation(LOC, true));

		// a later use retries once the cooldown has passed and the service is back
		AbstractGitLabDownloader.clearFailedDownloads();
		serviceUp();
		assertEquals(0.5, prov.getValue(LOC), 1e-9);
	}

	@Test
	public void failedDownloadIsNotRetriedDuringCooldown() throws IOException {
		serviceDown();
		CONUS_SiteDataProvider z1 = provider(SiteData.TYPE_DEPTH_TO_1_0);
		CONUS_SiteDataProvider z25 = provider(SiteData.TYPE_DEPTH_TO_2_5);

		assertThrows(IOException.class, () -> z1.getValue(LOC));
		assertEquals(1, requests.get());

		// same provider again, and another type of the same version: no new request (and no new dialog)
		assertThrows(IOException.class, () -> z1.getValue(LOC));
		assertThrows(IOException.class, () -> z25.getValue(LOC));
		assertFalse(z25.hasDataForLocation(LOC, true));
		assertEquals("must not retry during the cooldown", 1, requests.get());

		// even with the service back, the cooldown holds
		serviceUp();
		assertThrows(IOException.class, () -> z25.getValue(LOC));
		assertEquals(1, requests.get());

		// once the cooldown has passed, the next use downloads
		AbstractGitLabDownloader.clearFailedDownloads();
		assertEquals(2.0, z25.getValue(LOC), 1e-9);
		assertEquals(2, requests.get());
	}

	@Test
	public void challengePageIsNotCached() throws IOException {
		// e.g. a Cloudflare challenge served with 200 instead of a zip
		status = 200;
		body = "<html>Just a moment...</html>".getBytes(StandardCharsets.UTF_8);
		CONUS_SiteDataProvider prov = provider();

		assertThrows(IOException.class, () -> prov.getValue(LOC));
		assertFalse("partial extraction must not be cached", Files.exists(cachedData()));
	}

	@Test
	public void unreachableServiceFailsOnUse() throws IOException {
		server.stop(0);
		CONUS_SiteDataProvider prov = provider();
		assertThrows(IOException.class, () -> prov.getValue(LOC));
	}

	@Test
	public void versionChangeDoesNotDownload() throws IOException {
		serviceDown();
		CONUS_SiteDataProvider prov = provider();
		prov.getAdjustableParameterList().getParameter(CONUS_SiteDataProvider.VERSION_PARAM_NAME)
				.setValue(CONUS_Versions.NSHM18);
		assertEquals(0, requests.get());
	}

	@Test
	public void providerListSkipsUnavailableProvider() throws IOException {
		serviceUp();
		CONUS_SiteDataProvider loaded = provider();
		loaded.getValue(LOC); // now in memory
		serviceDown();
		FileUtils.deleteDirectory(cachedData().toFile());
		CONUS_SiteDataProvider failing = provider();

		ArrayList<SiteData<?>> provs = new ArrayList<>(List.of(failing, loaded));
		OrderedSiteDataProviderList list = new OrderedSiteDataProviderList(provs);

		List<SiteDataValue<?>> best = list.getBestAvailableData(LOC);
		assertEquals(1, best.size());
		assertEquals(0.5, (Double) best.get(0).getValue(), 1e-9);
		assertEquals(1, list.getAllAvailableData(LOC).size());
	}

	/** Mimics the GitLab archive layout: everything nested under a top-level folder. */
	private static byte[] siteDataZip() throws IOException {
		String csv = "# test data\nlat,lon,z1p0,z2p5,zsed\n34.0,-118.0,0.5,2.0,1000\n";
		String geojson = "{\"type\":\"Feature\",\"properties\":{\"name\":\"Test\",\"spacing\":0.01},"
				+ "\"geometry\":{\"type\":\"Polygon\",\"coordinates\":[[[-118.1,33.9],[-117.9,33.9],"
				+ "[-117.9,34.1],[-118.1,34.1],[-118.1,33.9]]]}}";
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
			for (String[] e : new String[][] {
					{"nshm-conus-test/site-data/test.csv", csv},
					{"nshm-conus-test/site-data/test.geojson", geojson}}) {
				zip.putNextEntry(new ZipEntry(e[0]));
				zip.write(e[1].getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		return bytes.toByteArray();
	}
}
