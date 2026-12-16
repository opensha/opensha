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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.commons.io.FileUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.opensha.commons.data.siteData.impl.CONUS_SiteDataProvider;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationList;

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
	public void cachedDataWorksWhileServiceDown() throws IOException {
		serviceUp();
		assertEquals(0.5, provider().getValue(LOC), 1e-9);
		assertEquals(1, requests.get());

		// a new session (new provider) during an outage loads from the cache without contacting GitLab
		serviceDown();
		CONUS_SiteDataProvider prov = provider();
		assertEquals(0.5, prov.getValue(LOC), 1e-9);
		assertTrue(prov.hasDataForLocation(LOC, true));

		// the strict list lookup works, and the lenient one reports no failure
		OrderedSiteDataProviderList list = new OrderedSiteDataProviderList(new ArrayList<>(List.of(prov)));
		assertEquals(0.5, (Double) list.getBestAvailableData(LOC, SiteData.TYPE_DEPTH_TO_1_0).getValue(), 1e-9);
		Map<SiteData<?>, Exception> failures = new LinkedHashMap<>();
		assertEquals(1, list.getBestAvailableData(LOC, failures).size());
		assertTrue(failures.isEmpty());
		assertEquals("cached data must not contact the service", 1, requests.get());
	}

	@Test
	public void serviceDownFailsOnUseNotConstruction() throws IOException {
		serviceDown();
		CONUS_SiteDataProvider prov = provider();
		assertEquals(0, requests.get());

		assertThrows(IOException.class, () -> prov.getValue(LOC));
		assertEquals(1, requests.get());
		assertFalse("failed download must not be cached", Files.exists(cachedData()));
		// OrderedSiteDataProviderList relies on this to skip a broken provider; it's a use, so it retries
		assertFalse(prov.hasDataForLocation(LOC, true));
		assertEquals(2, requests.get());

		// nothing about the failure is remembered: the next use retries, and succeeds once the service is back
		serviceUp();
		assertEquals(0.5, prov.getValue(LOC), 1e-9);
		assertEquals(3, requests.get());
	}

	@Test
	public void failureNamesProviderAndCause() throws IOException {
		serviceDown();
		IOException e = assertThrows(IOException.class, () -> provider().getValue(LOC));
		assertTrue(e.getMessage(), e.getMessage().contains("NSHM-CONUS"));
		assertTrue(e.getMessage(), e.getMessage().contains("HTTP 503"));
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

	/** A list of a provider whose download fails, then one that has its data in memory. */
	private OrderedSiteDataProviderList failingThenLoaded() throws IOException {
		serviceUp();
		CONUS_SiteDataProvider loaded = provider();
		loaded.getValue(LOC); // now in memory
		serviceDown();
		FileUtils.deleteDirectory(cachedData().toFile());
		CONUS_SiteDataProvider failing = provider();
		requests.set(0);
		return new OrderedSiteDataProviderList(new ArrayList<>(List.of(failing, loaded)));
	}

	@Test
	public void providerListFailsByDefaultEvenWithFallback() throws IOException {
		// calculations must not silently run with data from a lower priority provider
		OrderedSiteDataProviderList list = failingThenLoaded();
		RuntimeException e = assertThrows(RuntimeException.class, () -> list.getBestAvailableData(LOC));
		assertTrue(e.getCause() instanceof IOException);
		assertThrows(RuntimeException.class, () -> list.getBestAvailableData(LOC, SiteData.TYPE_DEPTH_TO_1_0));
		assertThrows(RuntimeException.class, () -> list.getAllAvailableData(LOC));
		LocationList locs = new LocationList();
		locs.add(LOC);
		assertThrows(IOException.class, () -> list.getAllAvailableData(locs));
	}

	@Test
	public void providerListSkipsAndReportsFailuresWhenAsked() throws IOException {
		OrderedSiteDataProviderList list = failingThenLoaded();
		SiteData<?> failing = list.getProvider(0);

		Map<SiteData<?>, Exception> failures = new LinkedHashMap<>();
		List<SiteDataValue<?>> best = list.getBestAvailableData(LOC, failures);
		assertEquals(1, best.size());
		assertEquals("falls back to the next provider of the type", 0.5, (Double) best.get(0).getValue(), 1e-9);
		assertEquals(Set.of(failing), failures.keySet());
		assertEquals(1, requests.get());

		// a provider already in the map is not tried again within the same operation
		assertEquals(1, list.getAllAvailableData(LOC, failures).size());
		LocationList locs = new LocationList();
		locs.add(LOC);
		assertEquals(1, list.getAllAvailableData(locs, failures).size());
		assertEquals(1, requests.get());

		// a new operation (new map) tries it again
		Map<SiteData<?>, Exception> next = new LinkedHashMap<>();
		list.getAllAvailableData(LOC, next);
		assertEquals(Set.of(failing), next.keySet());
		assertEquals(2, requests.get());
		// skipping never disables anything by itself: that is the user's choice
		assertTrue(list.isEnabled(0));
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
