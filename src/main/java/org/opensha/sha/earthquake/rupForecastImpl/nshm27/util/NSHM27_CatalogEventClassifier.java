package org.opensha.sha.earthquake.rupForecastImpl.nshm27.util;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;

import org.opensha.commons.data.CSVFile;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.NSHM27_InvConfigFactory;
import org.opensha.sha.util.FocalMech;

import com.google.common.base.Strings;

/** Estimates crustal focal-mechanism fractions from the NSHM27 separated catalogs. */
public final class NSHM27_CatalogEventClassifier {

	private NSHM27_CatalogEventClassifier() {}

	/**
	 * Classifies a mechanism by its steepest principal axis (Frohlich, 1992, Fig. 2).
	 * A steep B, T, or P axis indicates strike-slip, reverse, or normal faulting, respectively.
	 * Left- and right-lateral strike-slip are pooled. The catalog supplies P and T plunges, so
	 * the B plunge follows from sin²(P) + sin²(T) + sin²(B) = 1 for three orthogonal axes.
	 * <p>
	 * The optional oblique filter applies the strict plunge thresholds in Frohlich (1992, Section 3),
	 * attributed to Frohlich and Apperson (1992). A mechanism needs B &gt; 60° for strike-slip,
	 * T &gt; 50° for reverse, or P &gt; 60° for normal. The thresholds were devised from shallow
	 * earthquakes and are used here as a sensitivity test for the mechanism mixture.
	 *
	 * @param pPlunge P-axis plunge in degrees below horizontal
	 * @param tPlunge T-axis plunge in degrees below horizontal
	 * @param filterOblique whether to exclude mechanisms that fail the plunge thresholds
	 * @return the mechanism type, or {@code null} if the plunges are missing, invalid, or filtered out
	 * @see <a href="https://doi.org/10.1016/0031-9201(92)90130-N">Frohlich (1992), Triangle diagrams</a>
	 * @see <a href="https://doi.org/10.1029/91TC02888">Frohlich and Apperson (1992), Earthquake focal mechanisms,
	 * moment tensors, and the consistency of seismic activity near plate boundaries</a>
	 */
	public static FocalMech classify(double pPlunge, double tPlunge, boolean filterOblique) {
		// The catalog rounds each plunge to 0.001°, so their sum can exceed 90° by at most 0.001°.
		if (!(pPlunge >= 0d && pPlunge <= 90d && tPlunge >= 0d && tPlunge <= 90d
				&& pPlunge + tPlunge <= 90.001d))
			return null;
		double sinP = Math.sin(Math.toRadians(pPlunge));
		double sinT = Math.sin(Math.toRadians(tPlunge));
		double sinBSquared = Math.max(0d, 1d - sinP * sinP - sinT * sinT);
		double bPlunge = Math.toDegrees(Math.asin(Math.sqrt(sinBSquared)));

		// Resolve exact ties in B, T, P order. Any axis that passes its cutoff is uniquely steepest.
		// sin²(B) > 0.75 is equivalent to B > 60°, without rounding the derived plunge at the cutoff.
		if (bPlunge >= pPlunge && bPlunge >= tPlunge)
			return !filterOblique || sinBSquared > 0.75d ? FocalMech.STRIKE_SLIP : null;
		if (tPlunge >= pPlunge)
			return !filterOblique || tPlunge > 50d ? FocalMech.REVERSE : null;
		return !filterOblique || pPlunge > 60d ? FocalMech.NORMAL : null;
	}

	private static class MechanismCounts {
		private int count;
		private double weight;
		private final EnumMap<FocalMech, Double> weightsByType = new EnumMap<>(FocalMech.class);

		private void add(FocalMech type, double eventWeight) {
			if (type == null)
				return;
			count++;
			weight += eventWeight;
			weightsByType.merge(type, eventWeight, Double::sum);
		}
	}

	private static int requireColumn(List<String> header, String name, File catalog) throws IOException {
		int index = header.indexOf(name);
		if (index < 0)
			throw new IOException("Missing column '"+name+"' in "+catalog);
		return index;
	}

	private static double parseValue(String value) {
		return value.isBlank() ? Double.NaN : Double.parseDouble(value.trim());
	}

	private static Object percentage(double part, double total) {
		return total > 0d ? 100d * (part / total) : "";
	}

	private static void addCatalogRows(String name, File catalog, CSVFile<Object> coverage,
			CSVFile<Object> mixture) throws IOException {
		CSVFile<String> csv = CSVFile.readFile(catalog, true);
		if (csv.getNumRows() == 0)
			throw new IOException("Empty catalog: "+catalog);
		List<String> header = csv.getLine(0);
		int crustalCol = requireColumn(header, "p_crustal", catalog);
		int pCol = requireColumn(header, "Ppl", catalog);
		int tCol = requireColumn(header, "Tpl", catalog);

		int crustalCount = 0;
		double crustalWeight = 0d;
		MechanismCounts nearest = new MechanismCounts();
		MechanismCounts obliqueExcluded = new MechanismCounts();
		for (int row=1; row<csv.getNumRows(); row++) {
			double crustalPercent = parseValue(csv.get(row, crustalCol));
			if (!Double.isFinite(crustalPercent) || crustalPercent <= 0d)
				continue;

			// The separated catalogs supply p_crustal on a percent scale. Each eligible event contributes
			// its fractional crustal weight to the coverage denominator, including events without a mechanism.
			double weight = crustalPercent / 100d;
			crustalCount++;
			crustalWeight += weight;
			double pPlunge = parseValue(csv.get(row, pCol));
			double tPlunge = parseValue(csv.get(row, tCol));
			nearest.add(classify(pPlunge, tPlunge, false), weight);
			obliqueExcluded.add(classify(pPlunge, tPlunge, true), weight);
		}

		addRows(name, "Nearest type", crustalCount, crustalWeight, nearest, coverage, mixture);
		addRows(name, "Oblique excluded", crustalCount, crustalWeight, obliqueExcluded, coverage, mixture);
	}

	private static void addRows(String name, String method, int crustalCount, double crustalWeight,
			MechanismCounts mechanisms, CSVFile<Object> coverage, CSVFile<Object> mixture) {
		coverage.addLine(name, method, crustalCount, mechanisms.count, crustalWeight, mechanisms.weight,
				percentage(mechanisms.weight, crustalWeight));
		// Normalize each mixture by the weight of mechanisms retained by that classification.
		double strikeSlip = mechanisms.weightsByType.getOrDefault(FocalMech.STRIKE_SLIP, 0d);
		double reverse = mechanisms.weightsByType.getOrDefault(FocalMech.REVERSE, 0d);
		double normal = mechanisms.weightsByType.getOrDefault(FocalMech.NORMAL, 0d);
		mixture.addLine(name, method, strikeSlip, percentage(strikeSlip, mechanisms.weight),
				reverse, percentage(reverse, mechanisms.weight), normal, percentage(normal, mechanisms.weight),
				mechanisms.weight);
	}

	private static void printTable(String title, CSVFile<Object> table) {
		int[] widths = new int[table.getNumCols()];
		String[][] cells = new String[table.getNumRows()][widths.length];
		for (int row=0; row<cells.length; row++) {
			for (int col=0; col<widths.length; col++) {
				Object value = table.get(row, col);
				String text = value instanceof Double ? String.format(Locale.ROOT, "%.2f", value) : value.toString();
				cells[row][col] = text.isEmpty() ? "-" : text;
				widths[col] = Math.max(widths[col], cells[row][col].length());
			}
		}

		StringBuilder border = new StringBuilder("+");
		for (int width : widths)
			border.append("-".repeat(width + 2)).append('+');
		System.out.println(title);
		System.out.println(border);
		for (int row=0; row<cells.length; row++) {
			StringBuilder line = new StringBuilder("|");
			for (int col=0; col<widths.length; col++) {
				String cell = col < 2 ? Strings.padEnd(cells[row][col], widths[col], ' ')
						: Strings.padStart(cells[row][col], widths[col], ' ');
				line.append(' ').append(cell).append(" |");
			}
			System.out.println(line);
			if (row == 0)
				System.out.println(border);
		}
		System.out.println(border);
	}

	/**
	 * Writes and prints focal-mechanism coverage and weighted mechanism mixtures for Izu (GNMI) and
	 * Kermadec (American Samoa), with and without oblique filtering. Optional arguments are the Izu
	 * catalog, Kermadec catalog, and output directory, in that order.
	 */
	public static void main(String[] args) throws IOException {
		if (args.length != 0 && args.length != 3)
			throw new IllegalArgumentException("Usage: NSHM27_CatalogEventClassifier [izu.csv ker.csv output_dir]");
		File izu, ker;
		if (args.length == 0) {
			izu = new File(NSHM27_InvConfigFactory.locateDataDirectory(), "catalogs/gnmi_gamma.csv");
			ker = new File(NSHM27_InvConfigFactory.locateDataDirectory(), "catalogs/amsam_gamma.csv");
		} else {
			izu = new File(args[0]);
			ker = new File(args[1]);
		}
		Path outputDir = Path.of(args.length == 0 ? "/tmp/nshm27-catalog-event-classifier" : args[2]);

		CSVFile<Object> coverage = new CSVFile<>(true);
		coverage.addLine("Catalog", "Classification", "Crustal events", "Retained mechanisms", "Crustal weight",
				"Retained mechanism weight", "Weighted coverage (%)");
		CSVFile<Object> mixture = new CSVFile<>(true);
		mixture.addLine("Catalog", "Classification", "Strike-slip weight", "Strike-slip (%)", "Reverse weight",
				"Reverse (%)", "Normal weight", "Normal (%)", "Total mechanism weight");
		addCatalogRows("izu", izu, coverage, mixture);
		addCatalogRows("ker", ker, coverage, mixture);

		Files.createDirectories(outputDir);
		coverage.writeToFile(outputDir.resolve("mechanism_coverage.csv").toFile());
		mixture.writeToFile(outputDir.resolve("weighted_mechanism_mixture.csv").toFile());
		printTable("Focal-mechanism coverage", coverage);
		System.out.println();
		printTable("Weighted focal-mechanism mixture", mixture);
		System.out.println();
		System.out.println("Wrote focal-mechanism tables to "+outputDir.toAbsolutePath());
	}
}
