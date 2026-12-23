package org.opensha.commons.data.siteData.servlet;

import static org.junit.Assert.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectOutputStream;
import java.net.InetSocketAddress;
import java.net.URLConnection;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.opensha.commons.data.siteData.impl.ThompsonVs30_2022;
import org.opensha.commons.geo.Location;

import com.sun.net.httpserver.HttpServer;

/**
 * A site data web service that is down or reports an error must surface as an IOException, so
 * callers can treat the provider as unavailable, and a request must not wait forever.
 */
public class SiteDataServletAccessorTest {

	private static final Location LOC = new Location(34.0, -118.0);

	private HttpServer server;
	private String url;

	@Before
	public void setUp() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		// replies like a servlet that hit an error: Boolean flag, then the message
		server.createContext("/", ex -> {
			try (InputStream in = ex.getRequestBody()) {
				in.readAllBytes();
			}
			ex.sendResponseHeaders(200, 0);
			try (ObjectOutputStream out = new ObjectOutputStream(ex.getResponseBody())) {
				out.writeObject(Boolean.FALSE);
				out.writeObject("data file unavailable");
			}
		});
		server.start();
		url = "http://127.0.0.1:" + server.getAddress().getPort() + "/servlet";
	}

	@After
	public void tearDown() {
		server.stop(0);
	}

	private SiteDataServletAccessor<Double> accessor(String url) throws IOException {
		return new SiteDataServletAccessor<>(new ThompsonVs30_2022(), url);
	}

	@Test
	public void serverErrorIsIOException() throws IOException {
		IOException e = assertThrows(IOException.class, () -> accessor(url).getValue(LOC));
		assertTrue(e.getMessage(), e.getMessage().contains("data file unavailable"));
	}

	@Test
	public void unreachableServerIsIOException() throws IOException {
		SiteDataServletAccessor<Double> acc = accessor(url);
		server.stop(0);
		assertThrows(IOException.class, () -> acc.getValue(LOC));
	}

	@Test
	public void connectionsHaveTimeouts() throws IOException {
		URLConnection conn = accessor(url).openServletConnection();
		assertEquals(SiteDataServletAccessor.CONNECT_TIMEOUT_MILLIS, conn.getConnectTimeout());
		assertEquals(SiteDataServletAccessor.READ_TIMEOUT_MILLIS, conn.getReadTimeout());
		assertTrue(conn.getConnectTimeout() > 0 && conn.getReadTimeout() > 0);
	}
}
