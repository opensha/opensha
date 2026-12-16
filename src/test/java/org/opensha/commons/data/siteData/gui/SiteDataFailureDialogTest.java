package org.opensha.commons.data.siteData.gui;

import static org.junit.Assert.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;
import org.opensha.commons.data.siteData.OrderedSiteDataProviderList;
import org.opensha.commons.data.siteData.SiteData;
import org.opensha.commons.data.siteData.SiteDataValue;
import org.opensha.commons.data.siteData.impl.CVM4BasinDepth;
import org.opensha.commons.data.siteData.impl.ThompsonVs30_2022;

/** The dialog text must name every failed provider, its cause, and what was used instead. */
public class SiteDataFailureDialogTest {

	@Test
	public void messageListsEveryFailureWithCauseAndReplacement() throws IOException {
		SiteData<?> vs30 = new ThompsonVs30_2022();
		SiteData<?> z25 = new CVM4BasinDepth(SiteData.TYPE_DEPTH_TO_2_5);
		Map<SiteData<?>, Exception> failures = new LinkedHashMap<>();
		failures.put(vs30, new IOException("Connection refused"));
		failures.put(z25, new UncheckedIOException(new IOException("HTTP 503")));
		List<SiteDataValue<?>> results = List.of(new SiteDataValue<>(SiteData.TYPE_VS30,
				SiteData.TYPE_FLAG_INFERRED, 760d, "Wills 2015"));

		String msg = SiteDataFailureDialog.buildMessage(failures, results);
		assertTrue(msg, msg.contains("These 2 site data providers are unavailable"));
		assertTrue(msg, msg.contains(vs30.getName()) && msg.contains(z25.getName()));
		assertTrue(msg, msg.contains("Connection refused") && msg.contains("HTTP 503"));
		assertTrue(msg, msg.contains("Used instead: Wills 2015"));
		assertTrue(msg, msg.contains("No other enabled provider returned " + SiteData.TYPE_DEPTH_TO_2_5));

		String batch = SiteDataFailureDialog.buildMessage(failures, null);
		assertFalse("no fallback lines without results", batch.contains("Used instead"));
	}

	@Test
	public void noFailuresMeansNoDialog() throws IOException {
		OrderedSiteDataProviderList list = OrderedSiteDataProviderList.createSiteDataProviderDefaults();
		// would need a display if it tried to show a dialog
		assertTrue(SiteDataFailureDialog.confirmContinue(null, list, new LinkedHashMap<>(), null));
	}
}
