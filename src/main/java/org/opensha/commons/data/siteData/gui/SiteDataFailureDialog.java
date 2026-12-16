package org.opensha.commons.data.siteData.gui;

import java.awt.Component;
import java.io.UncheckedIOException;
import java.util.Collection;
import java.util.Map;

import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;

import org.opensha.commons.data.siteData.OrderedSiteDataProviderList;
import org.opensha.commons.data.siteData.SiteData;
import org.opensha.commons.data.siteData.SiteDataValue;

/**
 * The one dialog a GUI shows after a site data lookup in which providers failed, e.g. because
 * their web service or download server is down. It lists every failed provider with the cause
 * and what was used instead, and lets the user either disable those providers for this session
 * and continue, or cancel the operation.
 * <p>
 * Use it with the lookups of {@link OrderedSiteDataProviderList} that take a failures map.
 * Calculations without a user should use the lookups without one, which fail instead.
 */
public class SiteDataFailureDialog {

	static final String DISABLE_AND_CONTINUE = "Disable and Continue";
	static final String CANCEL = "Cancel";

	private SiteDataFailureDialog() {}

	/**
	 * If any provider failed, shows one dialog listing them all. If the user chooses to continue,
	 * each failed provider is disabled in <code>list</code> (in memory only, so a new session
	 * tries it again) before this returns.
	 *
	 * @param parent dialog parent, may be null
	 * @param list the list to disable the failed providers in
	 * @param failures each provider that failed, with its cause
	 * @param results the values the lookup returned, to say which provider was used in place of
	 * a failed one; null for lookups that don't fall back (all providers or many locations)
	 * @return true to continue (also when nothing failed), false if the user cancelled
	 */
	public static boolean confirmContinue(Component parent, OrderedSiteDataProviderList list,
			Map<SiteData<?>, Exception> failures, Collection<? extends SiteDataValue<?>> results) {
		if (failures.isEmpty())
			return true;

		JTextArea area = new JTextArea(buildMessage(failures, results), 14, 60);
		area.setLineWrap(true);
		area.setWrapStyleWord(true);
		area.setEditable(false);
		area.setCaretPosition(0);

		Object[] options = { DISABLE_AND_CONTINUE, CANCEL };
		String title = failures.size() == 1 ? "Site Data Provider Unavailable" : "Site Data Providers Unavailable";
		int choice = JOptionPane.showOptionDialog(parent, new JScrollPane(area), title,
				JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
		if (choice != 0)
			return false; // Cancel, or the dialog was closed

		for (SiteData<?> provider : failures.keySet()) {
			int index = list.getIndexOf(provider);
			if (index >= 0)
				list.setEnabled(index, false);
		}
		return true;
	}

	static String buildMessage(Map<SiteData<?>, Exception> failures,
			Collection<? extends SiteDataValue<?>> results) {
		StringBuilder msg = new StringBuilder();
		msg.append(failures.size() == 1 ? "This site data provider is unavailable:\n"
				: "These " + failures.size() + " site data providers are unavailable:\n");
		for (Map.Entry<SiteData<?>, Exception> failure : failures.entrySet()) {
			SiteData<?> provider = failure.getKey();
			msg.append("\n- ").append(provider.getName()).append(" (").append(provider.getDataType()).append(")\n");
			msg.append("    ").append(describe(failure.getValue())).append("\n");
			if (results != null)
				msg.append("    ").append(replacement(provider.getDataType(), results)).append("\n");
		}
		msg.append("\nDisable and Continue: disables ").append(failures.size() == 1 ? "it" : "them")
				.append(" for this session and continues without ").append(failures.size() == 1 ? "it" : "them")
				.append(". To try ").append(failures.size() == 1 ? "it" : "them")
				.append(" again, enable ").append(failures.size() == 1 ? "it" : "them")
				.append(" in the site data provider list.");
		msg.append("\nCancel: stops this operation without changing anything.");
		return msg.toString();
	}

	private static String replacement(String type, Collection<? extends SiteDataValue<?>> results) {
		for (SiteDataValue<?> val : results) {
			if (type.equals(val.getDataType()))
				return "Used instead: " + (val.getSourceName() == null ? "another provider" : val.getSourceName());
		}
		return "No other enabled provider returned " + type + ", so it is left out.";
	}

	private static String describe(Exception e) {
		Throwable cause = e instanceof UncheckedIOException && e.getCause() != null ? e.getCause() : e;
		String msg = cause.getMessage();
		return msg == null || msg.isBlank() ? cause.getClass().getSimpleName() : msg;
	}

}
