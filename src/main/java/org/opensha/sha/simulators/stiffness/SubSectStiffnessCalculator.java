package org.opensha.sha.simulators.stiffness;

import java.awt.Color;
import java.awt.Font;
import java.awt.geom.Point2D;
import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipException;

import com.google.common.base.Preconditions;
import com.google.common.collect.Lists;
import org.dom4j.DocumentException;
import org.jfree.chart.annotations.XYTextAnnotation;
import org.jfree.chart.ui.TextAnchor;
import org.jfree.data.Range;
import org.opensha.commons.data.function.ArbitrarilyDiscretizedFunc;
import org.opensha.commons.data.function.DefaultXY_DataSet;
import org.opensha.commons.data.function.EvenlyDiscretizedFunc;
import org.opensha.commons.data.function.HistogramFunction;
import org.opensha.commons.data.function.XY_DataSet;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.utm.UTM;
import org.opensha.commons.gui.plot.GraphWidget;
import org.opensha.commons.gui.plot.GraphWindow;
import org.opensha.commons.gui.plot.PlotCurveCharacterstics;
import org.opensha.commons.gui.plot.PlotLineType;
import org.opensha.commons.gui.plot.PlotSpec;
import org.opensha.commons.util.DataUtils.MinMaxAveTracker;
import org.opensha.commons.util.cpt.CPT;
import org.opensha.commons.util.cpt.CPTVal;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemRupSet;
import org.opensha.sha.faultSurface.EvenlyGriddedSurface;
import org.opensha.sha.faultSurface.FaultSection;
import org.opensha.sha.faultSurface.RuptureSurface;
import org.opensha.sha.faultSurface.StirlingGriddedSurface;
import org.opensha.sha.simulators.stiffness.AggregatedStiffnessCalculator.AggregationMethod;
import org.opensha.sha.simulators.stiffness.AggregatedStiffnessCalculator.StiffnessAggregation;
import org.opensha.sha.simulators.stiffness.patches.PatchLocation;
import org.opensha.sha.simulators.stiffness.patches.StirlingSubSectPatchBuilder;
import org.opensha.sha.simulators.stiffness.patches.StirlingSubSectPatchBuilder.Placement;
import org.opensha.sha.simulators.stiffness.patches.SubSectPatchBuilder;
import org.opensha.sha.simulators.stiffness.patches.TriangularPatch;
import org.opensha.sha.simulators.stiffness.patches.TriangularSubSectPatchBuilder;
import scratch.UCERF3.utils.U3FaultSystemIO;

/**
 * Calculates normal, shear, and Coulomb stress changes between full fault sections or subsections.
 * Section IDs must be unique. They can start above zero, have gaps, and appear in any order.
 * Each section's surface is divided into rectangular or triangular patches. The calculator evaluates
 * the stress from unit slip on each source patch at the centroid of each receiver patch.
 * <p>
 * Results are returned as a {@link StiffnessDistribution}. Use {@link AggregatedStiffnessCalculator}
 * to combine patch interactions into section or rupture statistics.
 *
 * @author kevin
 */
public class SubSectStiffnessCalculator {

	/** @return whether aggregation and self-stiffness caps account for patch area */
	public boolean isAreaWeighted() {
		return patchGenerationStrategy != PatchGenerationStrategy.STIRLING_FILL_OVERLAP
				&& patchGenerationStrategy != PatchGenerationStrategy.STIRLING_CENTERED;
	}

	/** @return the square of the nominal grid spacing, in square meters, used to normalize patch areas */
	public double getReferencePatchArea() { return gridSpacing*gridSpacing*1e6; }

	private List<? extends FaultSection> subSects;
	private Map<Integer, Integer> idToIndexMap = null;

	private int utmZone;
	private char utmChar;

	private transient Map<FaultSection, List<PatchLocation>> patchesMap;

	private transient double[][] selfStiffnessCache;

	private transient AggregatedStiffnessCache[] caches;

	/**
	 * Selects the patch geometry and stiffness calculation. The Stirling strategies require a
	 * {@link StirlingGriddedSurface}.
	 */
	public enum PatchGenerationStrategy {
		/** Selects {@link #STIRLING_FILL} for Stirling surfaces and {@link #TRIANGULAR_NEAR_FAR} for other grids. */
		// Update the AUTO cache version when either calculation path changes its results.
		AUTO(17),
		/** Fixed-size square patches spaced to cover the surface with overlap as needed. */
		STIRLING_FILL_OVERLAP(1, Placement.FILL_OVERLAP),
		/** Fixed-size square patches centered in evenly divided along-strike and down-dip intervals. */
		STIRLING_CENTERED(1, Placement.CENTERED),
		/** Fits one area-preserving rectangle to each Stirling grid cell. */
		STIRLING_FILL(2, Placement.FILL),
		/** Splits each grid cell into triangles and uses the analytical triangle solution at all distances. */
		TRIANGULAR(TriangularSubSectPatchBuilder.VERSION),
		/**
		 * Uses the same triangle mesh as {@link #TRIANGULAR}, with analytical triangles nearby
		 * and RSQSim point-source quadrature farther away.
		 */
		TRIANGULAR_NEAR_FAR(1);

		private final int version;
		private final Placement stirlingPlacement;

		private PatchGenerationStrategy(int version) {
			this(version, null);
		}

		private PatchGenerationStrategy(int version, Placement stirlingPlacement) {
			this.version = version;
			this.stirlingPlacement = stirlingPlacement;
		}

		public int getVersion() {
			return version;
		}

		private boolean isStirling() {
			return stirlingPlacement != null;
		}

		private boolean usesFineStirlingGrid() {
			return stirlingPlacement == Placement.FILL_OVERLAP || stirlingPlacement == Placement.CENTERED;
		}
	}

	private final PatchGenerationStrategy patchGenerationStrategy;

	private double gridSpacing;
	private double lameLambda;
	private double lameMu;
	private double coeffOfFriction;
	private double selfStiffnessCap;

	public enum StiffnessType {
		SIGMA("ΔSigma", "&Delta;Sigma", "MPa", 0),
		TAU("ΔTau", "&Delta;Tau", "MPa", 1),
		CFF("ΔCFF", "&Delta;CFF", "MPa", 2);

		private String name;
		private String html;
		private String units;

		private StiffnessType(String name, String html, String units, int arrayIndex) {
			this.name = name;
			this.html = html;
			this.units = units;
		}

		@Override
		public String toString() {
			return name+" ("+units+")";
		}

		public String getName() {
			return name;
		}

		public String getHTML() {
			return html;
		}

		public String getUnits() {
			return units;
		}
	}

	/**
	 * Creates a calculator with {@link PatchGenerationStrategy#AUTO} and no self-stiffness cap.
	 *
	 * @param subSects full fault sections or subsections with unique section IDs
	 * @param gridSpacing nominal square-patch side length or surface grid spacing in km
	 * @param lameLambda Lamé's first parameter in MPa
	 * @param lameMu shear modulus in MPa
	 * @param coeffOfFriction coefficient of friction for Coulomb calculations
	 */
	public SubSectStiffnessCalculator(List<? extends FaultSection> subSects, double gridSpacing,
			double lameLambda, double lameMu, double coeffOfFriction) {
		this(subSects, gridSpacing, lameLambda, lameMu, coeffOfFriction, PatchGenerationStrategy.AUTO, 0d);
	}

	/**
	 * Creates a calculator with {@link PatchGenerationStrategy#AUTO} and the specified self-stiffness cap.
	 *
	 * @param subSects full fault sections or subsections with unique section IDs
	 * @param gridSpacing nominal square-patch side length or surface grid spacing in km
	 * @param lameLambda Lamé's first parameter in MPa
	 * @param lameMu shear modulus in MPa
	 * @param coeffOfFriction coefficient of friction for Coulomb calculations
	 * @param selfStiffnessCap CFF cap multiplier, with zero disabling the cap
	 */
	public SubSectStiffnessCalculator(List<? extends FaultSection> subSects, double gridSpacing,
			double lameLambda, double lameMu, double coeffOfFriction, double selfStiffnessCap) {
		this(subSects, gridSpacing, lameLambda, lameMu, coeffOfFriction, PatchGenerationStrategy.AUTO, selfStiffnessCap);
	}

	/**
	 * Creates a calculator with the specified patch strategy and self-stiffness cap.
	 *
	 * @param subSects full fault sections or subsections with unique section IDs
	 * @param gridSpacing nominal square-patch side length or surface grid spacing in km
	 * @param lameLambda Lamé's first parameter in MPa
	 * @param lameMu shear modulus in MPa
	 * @param coeffOfFriction coefficient of friction for Coulomb calculations
	 * @param strategy patch generation strategy, or {@code null} to use {@link PatchGenerationStrategy#AUTO}
	 * @param selfStiffnessCap CFF cap multiplier, with zero disabling the cap. See {@link #getSelfStiffnessCap()}.
	 */
	public SubSectStiffnessCalculator(List<? extends FaultSection> subSects, double gridSpacing,
			double lameLambda, double lameMu, double coeffOfFriction, PatchGenerationStrategy strategy,
			double selfStiffnessCap) {
		Preconditions.checkArgument(Double.isFinite(gridSpacing) && gridSpacing > 0, "Invalid patch spacing: %s", gridSpacing);
		this.patchGenerationStrategy = strategy == null ? PatchGenerationStrategy.AUTO : strategy;
		this.subSects = subSects;
		this.gridSpacing = gridSpacing;
		this.lameLambda = lameLambda;
		this.lameMu = lameMu;
		this.coeffOfFriction = coeffOfFriction;
		this.selfStiffnessCap = selfStiffnessCap;

		MinMaxAveTracker latTrack = new MinMaxAveTracker();
		MinMaxAveTracker lonTrack = new MinMaxAveTracker();
		for (FaultSection sect : subSects) {
			for (Location loc : sect.getFaultTrace()) {
				latTrack.addValue(loc.getLatitude());
				lonTrack.addValue(loc.getLongitude());
			}
		}

		double centerLat = latTrack.getMin() + 0.5*(latTrack.getMax() - latTrack.getMin());
		double centerLon = lonTrack.getMin() + 0.5*(lonTrack.getMax() - lonTrack.getMin());
		utmZone = UTM.calcZone(centerLon);
		utmChar = UTM.calcLetter(centerLat);
		//		System.out.println("UTM zone: "+utmZone+" "+utmChar);

		boolean indexed = true;
		for (int i=0; indexed&&i<subSects.size(); i++)
			indexed &= subSects.get(i).getSectionId() == i;
		if (!indexed) {
			// build mappings
			idToIndexMap = new HashMap<>(subSects.size());
			for (int i=0; i<subSects.size(); i++) {
				FaultSection sect = subSects.get(i);
				int id = sect.getSectionId();
				Preconditions.checkState(!idToIndexMap.containsKey(id),
						"Duplicate id=%s; 2nd encountered was '%s'", id, sect);
				idToIndexMap.put(id, i);
			}
		}
	}

	int index(int sectID) {
		return idToIndexMap == null ? sectID : idToIndexMap.get(sectID);
	}

	int index(FaultSection sect) {
		return idToIndexMap == null ? sect.getSectionId() : idToIndexMap.get(sect.getSectionId());
	}

	/** @return the supplied full fault sections or subsections in input order */
	public List<? extends FaultSection> getSubSects() {
		return subSects;
	}

	public List<PatchLocation> getPatches(FaultSection sect) {
		checkInitPatches();
		return patchesMap.get(sect);
	}

	/**
	 * Builds patches for the supplied section without using the calculator's patch cache.
	 *
	 * @param sect section whose surface will be divided into patches
	 * @return patch geometries and their geographic locations
	 */
	public List<PatchLocation> buildPatches(FaultSection sect) {
		// Only the fixed-square Stirling strategies interpolate centers and strikes
		// on a finer grid. Cell-based strategies use the grid at the requested spacing.
		double surfaceSpacing = patchGenerationStrategy.usesFineStirlingGrid()
				? gridSpacing / 10d : gridSpacing;
		RuptureSurface surface = sect.getFaultSurface(surfaceSpacing, false, isApplyAseisReduction());
		Preconditions.checkState(surface instanceof EvenlyGriddedSurface,
				"Patch generation requires EvenlyGriddedSurface; section %s supplies %s",
				sect.getSectionName(), surface == null ? "null" : surface.getClass().getName());
		PatchGenerationStrategy resolved = patchGenerationStrategy;
		if (resolved == PatchGenerationStrategy.AUTO)
			resolved = surface instanceof StirlingGriddedSurface
					? PatchGenerationStrategy.STIRLING_FILL : PatchGenerationStrategy.TRIANGULAR_NEAR_FAR;
		SubSectPatchBuilder builder = resolved.isStirling()
				? new StirlingSubSectPatchBuilder(gridSpacing, utmZone, utmChar, resolved.stirlingPlacement)
				: new TriangularSubSectPatchBuilder(utmZone, utmChar);
		return builder.buildPatches(sect, (EvenlyGriddedSurface)surface);
	}

	public boolean isApplyAseisReduction() {
		return false;
	}

	/** @return the configured strategy, including {@link PatchGenerationStrategy#AUTO} when selected */
	public PatchGenerationStrategy getPatchGenerationStrategy() {
		return patchGenerationStrategy;
	}

	private void checkInitPatches() {
		if (patchesMap == null) {
			synchronized (this) {
				if (patchesMap != null)
					return;
				System.out.println("Building source patches...");
				Map<FaultSection, List<PatchLocation>> patchesMap = new HashMap<>();
				MinMaxAveTracker patchCountTrack = new MinMaxAveTracker();
				for (FaultSection sect : subSects) {
					List<PatchLocation> myPatches = buildPatches(sect);
					Preconditions.checkState(myPatches.size() > 0, "must have at least 1 patch");
					patchCountTrack.addValue(myPatches.size());
					//					System.out.println(sect.getSectionName()+" has "+myPatches.size()
					//						+" patches, aveStrike="+sect.getFaultTrace().getAveStrike());
					//					System.out.println("\tStrike range: "+strikeTrack);
					//					System.out.println("\tLength range: "+lenTrack);
					//					System.out.println("\tWidth range: "+widthTrack);
					patchesMap.put(sect, myPatches);
				}
				System.out.println("Patch stats: "+patchCountTrack);
				this.patchesMap = patchesMap;
			}
		}
	}

	/**
	 * Calculates the patch-to-patch stress distribution between two sections.
	 *
	 * @param sourceSect section that slips
	 * @param receiverSect section where stress changes are evaluated
	 * @return patch-to-patch stress changes in MPa
	 */
	public StiffnessDistribution calcStiffnessDistribution(FaultSection sourceSect, FaultSection receiverSect) {
		return calcStiffnessDistribution(sourceSect.getSectionId(), receiverSect.getSectionId());
	}

	/**
	 * Calculates the patch-to-patch stress distribution using cached patch geometry and, when the cap is
	 * enabled, cached receiver self-stiffness.
	 *
	 * @param sourceID {@link FaultSection#getSectionId() section ID} of the source
	 * @param receiverID {@link FaultSection#getSectionId() section ID} of the receiver
	 * @return patch-to-patch stress changes in MPa
	 */
	public StiffnessDistribution calcStiffnessDistribution(int sourceID, int receiverID) {
		checkInitPatches();
		int sIndex = index(sourceID);
		int rIndex = index(receiverID);
		List<PatchLocation> sourcePatches = patchesMap.get(subSects.get(sIndex));
		List<PatchLocation> receiverPatches = patchesMap.get(subSects.get(rIndex));

		double[] selfStiffness = null;
		if (selfStiffnessCap > 0)
			selfStiffness = getSelfStiffness(rIndex, receiverPatches);

		return calcStiffnessDistribution(sourcePatches, receiverPatches, selfStiffness);
	}

	/**
	 * Calculates stress changes between the supplied patches. When receiver self-stiffness values are
	 * supplied, applies the configured cap to CFF before aggregation.
	 *
	 * @param sourcePatches patches that slip
	 * @param receiverPatches patches where stress changes are evaluated
	 * @param receiverSelfStiffness self-CFF in MPa for each receiver patch in list order, or {@code null}
	 *        for uncapped CFF
	 * @return patch-to-patch stress changes in MPa
	 */
	public StiffnessDistribution calcStiffnessDistribution(List<PatchLocation> sourcePatches,
			List<PatchLocation> receiverPatches, double[] receiverSelfStiffness) {
		if (receiverSelfStiffness != null)
			Preconditions.checkArgument(receiverSelfStiffness.length == receiverPatches.size(),
			"Expected %s receiver self-stiffness values, have %s", receiverPatches.size(), receiverSelfStiffness.length);
		double[][][] values = new double[StiffnessType.values().length][receiverPatches.size()][sourcePatches.size()];
		boolean useNearFarTriangles = patchGenerationStrategy == PatchGenerationStrategy.AUTO
				|| patchGenerationStrategy == PatchGenerationStrategy.TRIANGULAR_NEAR_FAR;
		NearFarTriangularStiffness nearFar = null;

		for (int r=0; r<receiverPatches.size(); r++) {
			PatchLocation receiver = receiverPatches.get(r);
			double receiverCap = Double.NaN;
			if (receiverSelfStiffness != null) {
				receiverCap = Math.abs(receiverSelfStiffness[r])*selfStiffnessCap;
				if (!Double.isFinite(receiverCap))
					throw new IllegalStateException("Nonfinite self-stiffness CFF cap for receiver patch "
							+r+": "+receiverSelfStiffness[r]);
			}
			for (int s=0; s<sourcePatches.size(); s++) {
				PatchLocation source = sourcePatches.get(s);
				double[] stiffness;
				if (useNearFarTriangles && source.patch instanceof TriangularPatch triangle) {
					if (nearFar == null)
						nearFar = new NearFarTriangularStiffness(lameLambda, lameMu);
					stiffness = nearFar.calcStiffness(triangle, receiver.patch);
				} else {
					stiffness = StiffnessCalc.calcStiffness(lameLambda, lameMu, source.patch, receiver.patch);
				}
				double sigma, tau, cff;
				if (stiffness == null) {
					sigma = Double.NaN;
					tau = Double.NaN;
					cff = Double.NaN;
				} else {
					sigma = stiffness[0];
					tau = stiffness[1];
					cff = StiffnessCalc.calcCoulombStress(tau, sigma, coeffOfFriction);
					if (receiverSelfStiffness != null) {
						double cap = receiverCap;
						if (isAreaWeighted()) {
							// Self-CFF uses the receiver as its source. Normalize both
							// source areas before comparing, then restore physical stress.
							cap *= source.patch.area/receiver.patch.area;
						}
						if (cff > cap)
							cff = cap;
						else if (cff < -cap)
							cff = -cap;
					}
				}
				values[StiffnessType.SIGMA.ordinal()][r][s] = sigma;
				values[StiffnessType.TAU.ordinal()][r][s] = tau;
				values[StiffnessType.CFF.ordinal()][r][s] = cff;
			}
		}

		return new StiffnessDistribution(sourcePatches, receiverPatches, values, isAreaWeighted() ? getReferencePatchArea() : Double.NaN);
	}

	private double[] getSelfStiffness(int sectIndex, List<PatchLocation> receiverPatches) {
		if (selfStiffnessCache == null) {
			synchronized (this) {
				if (selfStiffnessCache == null)
					selfStiffnessCache = new double[subSects.size()][];
			}
		}
		if (selfStiffnessCache[sectIndex] == null) {
			// calculate it
			selfStiffnessCache[sectIndex] = calcSelfStiffness(receiverPatches);
		}
		return selfStiffnessCache[sectIndex];
	}

	public double[] calcSelfStiffness(List<PatchLocation> patches) {
		double[] values = new double[patches.size()];
		for (int r=0; r<values.length; r++) {
			PatchLocation receiver = patches.get(r);
			double[] stiffness = StiffnessCalc.calcStiffness(
					lameLambda, lameMu, receiver.patch, receiver.patch);
			Preconditions.checkState(stiffness != null,
					"Cannot calculate self-stiffness for patch %s at %s", r, receiver.center);
			values[r] = StiffnessCalc.calcCoulombStress(stiffness[1], stiffness[0], coeffOfFriction);
			Preconditions.checkState(Double.isFinite(values[r]),
					"Nonfinite self-stiffness CFF for patch %s at %s: %s", r, receiver.center, values[r]);
		}
		return values;
	}

	public static class LogDistributionPlot {
		public final PlotSpec negativeSpec;
		public final PlotSpec positiveSpec;
		public final Range xRange;
		public final Range yRange;

		public LogDistributionPlot(PlotSpec negativeSpec, PlotSpec positiveSpec, Range xRange, Range yRange) {
			this.negativeSpec = negativeSpec;
			this.positiveSpec = positiveSpec;
			this.xRange = xRange;
			this.yRange = yRange;
		}

		public void plotInGW(GraphWindow gw) {
			GraphWidget widget = gw.getGraphWidget();
			List<PlotSpec> specs = Lists.newArrayList(negativeSpec, positiveSpec);
			List<Range> xRanges = Lists.newArrayList(xRange, xRange);
			List<Range> yRanges = Lists.newArrayList(yRange);
			widget.getGraphPanel().setxAxisInverteds(new boolean[] { true, false });
			widget.setMultiplePlotSpecs(specs, xRanges, yRanges);
			widget.setX_Log(true);
			gw.setVisible(true);
		}
	}

	public LogDistributionPlot plotDistributionHistograms(StiffnessDistribution dist, StiffnessType type,
			int sourceID, int receiverID) {
		double[][] vals = dist.get(type);

		int totSize = 0;
		for (double[] sub : vals)
			totSize += sub.length;

		double[] flattened = new double[totSize];
		int index = 0;
		for (double[] sub : vals) {
			System.arraycopy(sub, 0, flattened, index, sub.length);
			index += sub.length;
		}

		StiffnessAggregation result = new StiffnessAggregation(flattened, flattened.length);

		double maxAbsVal = Math.abs(result.get(AggregationMethod.MIN));
		maxAbsVal = Math.max(maxAbsVal, Math.abs(result.get(AggregationMethod.MAX)));
		if (maxAbsVal > 10d)
			maxAbsVal = 10d*Math.ceil(maxAbsVal/2d);
		else
			maxAbsVal = Math.ceil(maxAbsVal);
		double logMax = Math.max(Math.ceil(Math.log10(maxAbsVal)),
				// allow it to go up to 1e2 to capture the sum (but don't if unnecessary)
				Math.min(2d, Math.ceil(Math.log10(Math.abs(result.get(AggregationMethod.SUM))))));
		double logMin = -1;
		for (double[] inner : vals) {
			for (double val : inner) {
				double abs = Math.abs(val);
				if (val > 0)
					logMin = Math.min(logMin, Math.log10(abs));
			}
		}
		logMin = Math.max(-8, Math.floor(logMin));

		double logDelta = 0.1;

		HistogramFunction posLogVals = HistogramFunction.getEncompassingHistogram(
				logMin, logMax, logDelta);
		HistogramFunction negLogVals = new HistogramFunction(
				posLogVals.getMinX(), posLogVals.getMaxX(), posLogVals.size());

		for (double[] innerVals : vals) {
			for (double val : innerVals) {
				if (val > 0d) {
					int ind = posLogVals.getClosestXIndex(Math.log10(val));
					posLogVals.add(ind, 1d);
				} else if (val == 0d) {
					posLogVals.add(0, 1d);
				} else {
					int ind = negLogVals.getClosestXIndex(Math.log10(-val));
					negLogVals.add(ind, 1d);
				}
			}
		}

		double maxY = Math.max(negLogVals.getMaxY(), posLogVals.getMaxY());
		maxY *= 1.1;

		Range xRange = new Range(Math.pow(10, logMin), Math.pow(10, logMax));
		Range yRange = new Range(0d, maxY);

		List<PlotSpec> specs = new ArrayList<>();

		double annOuterX = Math.pow(10, logMin + 0.95*(logMax - logMin));
		double annInnerX = Math.pow(10, logMin + 0.05*(logMax - logMin));
		double annY1 = 0.94*maxY;
		double annY2 = 0.88*maxY;
		double maxVertY = 0.87*maxY;
		PlotSpec negativeSpec = null;
		PlotSpec positiveSpec = null;

		DecimalFormat pDF = new DecimalFormat("0.0%");
		for (boolean positive : new boolean[] {false, true}) {
			ArbitrarilyDiscretizedFunc hist = new ArbitrarilyDiscretizedFunc();
			if (positive)
				for (Point2D pt : posLogVals)
					hist.set(Math.pow(10, pt.getX()), pt.getY());
			else
				for (Point2D pt : negLogVals)
					hist.set(Math.pow(10, pt.getX()), pt.getY());

			List<XY_DataSet> funcs = new ArrayList<>();
			List<PlotCurveCharacterstics> chars = new ArrayList<>();

			funcs.add(hist);
			chars.add(new PlotCurveCharacterstics(PlotLineType.HISTOGRAM, 1f, Color.GRAY));

			List<XYTextAnnotation> anns = new ArrayList<>();
			Font annFont = new Font(Font.SANS_SERIF, Font.BOLD, 18);

			String percentText;
			if (positive)
				percentText = pDF.format(result.get(AggregationMethod.FRACT_POSITIVE))+"≥0";
			else
				percentText = pDF.format(1d-result.get(AggregationMethod.FRACT_POSITIVE))+"<0";
			XYTextAnnotation percentAnn = new XYTextAnnotation(percentText, annInnerX, annY1);
			if (positive)
				percentAnn.setTextAnchor(TextAnchor.BOTTOM_LEFT);
			else
				percentAnn.setTextAnchor(TextAnchor.BOTTOM_RIGHT);
			percentAnn.setFont(annFont);
			percentAnn.setPaint(Color.BLACK);
			anns.add(percentAnn);

			if (!positive) {
				XYTextAnnotation meanAnn = new XYTextAnnotation("mean="+getValStr(result.get(AggregationMethod.MEAN)),
						annOuterX, annY1);
				meanAnn.setTextAnchor(TextAnchor.BOTTOM_LEFT);
				meanAnn.setFont(annFont);
				meanAnn.setPaint(Color.BLACK);
				anns.add(meanAnn);
			}
			if (positive == isPositive(result.get(AggregationMethod.MEAN))) {
				XY_DataSet meanXY = new DefaultXY_DataSet();
				meanXY.set(Math.abs(result.get(AggregationMethod.MEAN)), 0d);
				meanXY.set(Math.abs(result.get(AggregationMethod.MEAN)), maxVertY);
				//				meanXY.setName("mean="+getValStr(result.mean));
				funcs.add(meanXY);
				chars.add(new PlotCurveCharacterstics(PlotLineType.SOLID, 3f, Color.BLACK));
			}

			if (!positive) {
				XYTextAnnotation medianAnn = new XYTextAnnotation("mdn.="+getValStr(result.get(AggregationMethod.MEDIAN)),
						annOuterX, annY2);
				medianAnn.setTextAnchor(TextAnchor.BOTTOM_LEFT);
				medianAnn.setFont(annFont);
				medianAnn.setPaint(Color.BLUE);
				anns.add(medianAnn);
			}
			if (positive == isPositive(result.get(AggregationMethod.MEDIAN))) {
				XY_DataSet medianXY = new DefaultXY_DataSet();
				medianXY.set(Math.abs(result.get(AggregationMethod.MEDIAN)), 0d);
				medianXY.set(Math.abs(result.get(AggregationMethod.MEDIAN)), maxVertY);
				//				medianXY.setName("mdn.="+getValStr(result.median));
				funcs.add(medianXY);
				chars.add(new PlotCurveCharacterstics(PlotLineType.SOLID, 3f, Color.BLUE));
			}

			if (positive) {
				XYTextAnnotation sumAnn = new XYTextAnnotation("sum="+getValStr(result.get(AggregationMethod.SUM)),
						annOuterX, annY2);
				sumAnn.setTextAnchor(TextAnchor.BOTTOM_RIGHT);
				sumAnn.setFont(annFont);
				sumAnn.setPaint(Color.RED);
				anns.add(sumAnn);
			}
			if (positive == isPositive(result.get(AggregationMethod.SUM))) {
				XY_DataSet sumXY = new DefaultXY_DataSet();
				sumXY.set(Math.abs(result.get(AggregationMethod.SUM)), 0d);
				sumXY.set(Math.abs(result.get(AggregationMethod.SUM)), maxVertY);
				//				sumXY.setName("sum="+getValStr(result.sum));
				funcs.add(sumXY);
				chars.add(new PlotCurveCharacterstics(PlotLineType.SOLID, 3f, Color.RED));
			}

			if (positive) {
				XYTextAnnotation boundsAnn = new XYTextAnnotation(
						"["+getValStr(result.get(AggregationMethod.MIN))+","+getValStr(result.get(AggregationMethod.MAX))+"]",
						annOuterX, annY1);
				boundsAnn.setTextAnchor(TextAnchor.BOTTOM_RIGHT);
				boundsAnn.setFont(annFont);
				boundsAnn.setPaint(Color.DARK_GRAY);
				anns.add(boundsAnn);
			}
			if (positive == isPositive(result.get(AggregationMethod.MIN))) {
				XY_DataSet lowerXY = new DefaultXY_DataSet();
				lowerXY.set(Math.abs(result.get(AggregationMethod.MIN)), 0d);
				lowerXY.set(Math.abs(result.get(AggregationMethod.MIN)), maxVertY);
				//				lowerXY.setName("bounds=["+getValStr(result.min)+","+getValStr(result.max)+"]");
				funcs.add(lowerXY);
				chars.add(new PlotCurveCharacterstics(PlotLineType.DASHED, 2f, Color.DARK_GRAY));
			}

			if (positive == isPositive(result.get(AggregationMethod.MAX))) {
				XY_DataSet upperXY = new DefaultXY_DataSet();
				upperXY.set(Math.abs(result.get(AggregationMethod.MAX)), 0d);
				upperXY.set(Math.abs(result.get(AggregationMethod.MAX)), maxVertY);
				funcs.add(upperXY);
				chars.add(new PlotCurveCharacterstics(PlotLineType.DASHED, 2f, Color.DARK_GRAY));
			}

			String title = type.name+" Distribution";
			if (sourceID >= 0 && receiverID >= 0)
				title += ", "+sourceID+" => "+receiverID;
			String xAxisLabel = type.name+" ("+type.units+")";
			if (!positive)
				xAxisLabel = "-"+xAxisLabel;
			PlotSpec spec = new PlotSpec(funcs, chars, title, xAxisLabel, "Count");
			if (positive)
				positiveSpec = spec;
			else
				negativeSpec = spec;
			spec.setLegendVisible(false);
			spec.setPlotAnnotations(anns);
			specs.add(spec);
		}

		return new LogDistributionPlot(negativeSpec, positiveSpec, xRange, yRange);
	}

	private boolean isPositive(double value) {
		return value >= 0d;
	}

	private static final DecimalFormat df1 = new DecimalFormat("0.0");
	private static final DecimalFormat df2 = new DecimalFormat("0.00");
	private static final DecimalFormat df3 = new DecimalFormat("0.000");
	private static final DecimalFormat dfE = new DecimalFormat("0.0E0");

	private static String getValStr(double val) {
		double abs = Math.abs(val);
		if (abs >= 1)
			return df1.format(val);
		if (abs >= 0.1)
			return df2.format(val);
		if (abs >= 0.01)
			return df3.format(val);
		return dfE.format(val).toLowerCase();
	}

	/**
	 * @return calculated UTM zone for the center of the fault region
	 */
	public int getUTMZone() {
		return utmZone;
	}

	/**
	 * @return calculated UTM letter for the center of the fault region
	 */
	public char getUTMLetter() {
		return utmChar;
	}

	/**
	 * @return nominal square-patch side length or surface grid spacing in km
	 */
	public double getGridSpacing() {
		return gridSpacing;
	}

	/**
	 * @return Lamé's first parameter in MPa
	 */
	public double getLameLambda() {
		return lameLambda;
	}

	/**
	 * @return shear modulus in MPa
	 */
	public double getLameMu() {
		return lameMu;
	}

	/**
	 * @return coefficient of friction used in Coulomb stress change calculations
	 */
	public double getCoeffOfFriction() {
		return coeffOfFriction;
	}

	/**
	 * The CFF cap uses symmetric bounds based on the magnitude of the receiver's self-CFF.
	 * Area-weighted strategies also scale the bounds by the ratio of source patch area to receiver patch area.
	 *
	 * @return cap multiplier, with zero disabling the cap in section-to-section calculations
	 */
	public double getSelfStiffnessCap() {
		return selfStiffnessCap;
	}

	/**
	 * Patch-to-patch stress values indexed by type, receiver, and source, or per-receiver statistics after aggregation.
	 */
	public static class StiffnessDistribution {
		public final List<PatchLocation> sourcePatches;
		public final List<PatchLocation> receiverPatches;

		private final double[][][] values;
		private final double referenceArea;

		StiffnessDistribution(List<PatchLocation> sourcePatches, List<PatchLocation> receiverPatches,
				double[][][] values) {
			this(sourcePatches,receiverPatches,values,Double.NaN);
		}

		StiffnessDistribution(List<PatchLocation> sourcePatches, List<PatchLocation> receiverPatches,
				double[][][] values, double referenceArea) {
			this.referenceArea=referenceArea;
			this.sourcePatches = sourcePatches;
			this.receiverPatches = receiverPatches;
			Preconditions.checkState(values.length == StiffnessType.values().length);
			this.values = values;
		}

		public StiffnessDistribution receiverAggregate(AggregationMethod method) {
			Preconditions.checkState(method.isTerminal());
			double[][][] agg = new double[values.length][][];
			for (int t = 0; t < agg.length; t++) {
				if (values[t] == null)
					continue;
				agg[t] = new double[values[t].length][1];
				for (int r = 0; r < agg[t].length; r++) {
					double result;
					if (Double.isFinite(referenceArea) && sourcePatches != null) {
						double[] normalized = new double[sourcePatches.size()],
								weights = new double[sourcePatches.size()];
						for (int i = 0; i < weights.length; i++) {
							weights[i] = sourcePatches.get(i).patch.area / referenceArea;
							normalized[i] = values[t][r][i] / weights[i];
						}
						result = method.calculate(normalized, weights);
					} else {
						result = method.calculate(values[t][r]);
					}
					agg[t][r] = new double[] { result };
				}
			}

			return new StiffnessDistribution(null, receiverPatches, agg, referenceArea);
		}

		public StiffnessDistribution add(StiffnessDistribution o) {
			double[][][] combined = new double[values.length][][];
			for (int t=0; t<combined.length; t++) {
				if (values[t] == null || o.values[t] == null)
					continue;
				combined[t] = new double[values[t].length+o.values[t].length][];
				int ind = 0;
				for (double[] sourceVals : values[t])
					combined[t][ind++] = sourceVals;
				for (double[] sourceVals : o.values[t])
					combined[t][ind++] = sourceVals;
			}
			List<PatchLocation> newSourcePatches = null;
			if (this.sourcePatches != null && this.sourcePatches.equals(o.sourcePatches))
				newSourcePatches = sourcePatches;
			Preconditions.checkArgument(Double.compare(referenceArea,o.referenceArea) == 0,
					"Cannot combine stiffness distributions with different area conventions");
			List<PatchLocation> newReceivers=null;
			if (receiverPatches != null && o.receiverPatches != null) {
				newReceivers=new ArrayList<>(receiverPatches);
				newReceivers.addAll(o.receiverPatches);
			}
			return new StiffnessDistribution(newSourcePatches,newReceivers,combined,referenceArea);
		}

		public double[][] get(StiffnessType type) {
			return values[type.ordinal()];
		}
	}

	public synchronized AggregatedStiffnessCache getAggregationCache(StiffnessType type) {
		if (caches == null)
			caches = new AggregatedStiffnessCache[StiffnessType.values().length];
		if (caches[type.ordinal()] == null)
			caches[type.ordinal()] = new AggregatedStiffnessCache(this, type);
		return caches[type.ordinal()];
	}

	public synchronized void clearCaches() {
		selfStiffnessCache = null;
		if (caches != null)
			for (AggregatedStiffnessCache cache : caches)
				if (cache != null)
					cache.clear();
	}

	public static CPT getLogCPT(double maxVal, boolean positive) {

		Color minColor, oneColor, maxColor;
		if (positive) {
			minColor = new Color(255, 220, 220);
			oneColor = new Color(255, 0, 0);
			maxColor = new Color(100, 0, 0);
		} else {
			minColor = new Color(220, 220, 255);
			oneColor = new Color(0, 0, 255);
			maxColor = new Color(0, 0, 100);
		}
		CPT cpt = new CPT(-4, 0, minColor, oneColor);
		cpt.add(new CPTVal(cpt.getMaxValue(), oneColor, (float)Math.log10(maxVal), maxColor));
		cpt.setBelowMinColor(Color.WHITE);
		cpt.setAboveMaxColor(maxColor);
		return cpt;
	}

	public static CPT getPreferredPosNegCPT() {
		return getPreferredPosNegCPT(10d);
	}

	public static CPT getPreferredPosNegCPT(double maxVal) {
		CPT posLogCPT = getLogCPT(maxVal, true);
		CPT negLogCPT = getLogCPT(maxVal, false);
		EvenlyDiscretizedFunc logDiscr = new EvenlyDiscretizedFunc(posLogCPT.getMinValue(), posLogCPT.getMaxValue(), 100);
		CPT cpt = new CPT();
		for (int i=logDiscr.size(); --i>0;) {
			double x1 = logDiscr.getX(i); // abs larger value, neg smaller
			double x2 = logDiscr.getX(i-1); // abs smaller value, neg larger
			Color c1 = negLogCPT.getColor((float)x1);
			Color c2 = negLogCPT.getColor((float)x2);
			cpt.add(new CPTVal(-(float)Math.pow(10, x1), c1, -(float)Math.pow(10, x2), c2));
		}
		cpt.add(new CPTVal(cpt.getMaxValue(), cpt.getMaxColor(), 0f, Color.WHITE));
		cpt.add(new CPTVal(0f, Color.WHITE, (float)Math.pow(10, posLogCPT.getMinValue()),
				posLogCPT.getMinColor()));
		for (int i=0; i<logDiscr.size()-1; i++) {
			double x1 = logDiscr.getX(i);
			double x2 = logDiscr.getX(i+1);
			Color c1 = posLogCPT.getColor((float)x1);
			Color c2 = posLogCPT.getColor((float)x2);
			cpt.add(new CPTVal((float)Math.pow(10, x1), c1, (float)Math.pow(10, x2), c2));
		}
		cpt.setBelowMinColor(cpt.getMinColor());
		cpt.setAboveMaxColor(cpt.getMaxColor());
		return cpt;
	}

	public static void main(String[] args) throws ZipException, IOException, DocumentException {
		//		System.out.println(Joiner.on(",").join(calcFullOverlapCenters(7, 2)));
		//		System.out.println(Joiner.on(",").join(calcFullOverlapCenters(5.5, 2)));
		//		System.out.println(Joiner.on(",").join(calcFullOverlapCenters(5, 2)));
		//		System.out.println(Joiner.on(",").join(calcFullOverlapCenters(5, 1)));
		//		System.exit(0);
		File fssFile = new File("/home/kevin/Simulators/catalogs/rundir4983_stitched/fss/"
				+ "rsqsim_sol_m6.5_skip5000_sectArea0.2.zip");
		FaultSystemRupSet rupSet = U3FaultSystemIO.loadRupSet(fssFile);
		double lambda = 30000;
		double mu = 30000;
		double coeffOfFriction = 0.5;
		//		SubSectStiffnessCalculator calc = new SubSectStiffnessCalculator(
		//				rupSet.getFaultSectionDataList(), 2d, lambda, mu, coeffOfFriction);
		SubSectStiffnessCalculator calc = new SubSectStiffnessCalculator(
				rupSet.getFaultSectionDataList(), 1d, lambda, mu, coeffOfFriction);

		System.out.println(calc.utmZone+" "+calc.utmChar);

		//		FaultSection[] sects = {
		////				calc.subSects.get(1836), calc.subSects.get(1837),
		//				calc.subSects.get(622), calc.subSects.get(1778),
		////				calc.subSects.get(625), calc.subSects.get(1772),
		////				calc.subSects.get(771), calc.subSects.get(1811)
		//		};
		//
		//		StiffnessType type = StiffnessType.CFF;
		//
		//		List<AggregatedStiffnessCalculator> aggregators = new ArrayList<>();
		//
		//		aggregators.add(AggregatedStiffnessCalculator.builder(type, calc)
		//				.receiverPatchAgg(AggregationMethod.SUM).sectToSectAgg(AggregationMethod.SUM).get());
		//		aggregators.add(AggregatedStiffnessCalculator.builder(type, calc)
		//				.receiverPatchAgg(AggregationMethod.SUM).sectToSectAgg(AggregationMethod.FRACT_POSITIVE).get());
		//		aggregators.add(AggregatedStiffnessCalculator.builder(type, calc)
		//				.sectToSectAgg(AggregationMethod.FRACT_POSITIVE).get());
		//
		//		for (int r=0; r<sects.length; r++) {
		//			for (int s=0; s<sects.length; s++) {
		//				if (r == s)
		//					continue;
		//				FaultSection source = sects[s];
		//				FaultSection receiver = sects[r];
		//				System.out.println("Source: "+source.getSectionName());
		//				System.out.println("Receiver: "+receiver.getSectionName());
		//
		//				for (AggregatedStiffnessCalculator aggCalc : aggregators)
		//					System.out.println("\t"+aggCalc+": "+aggCalc.calc(source, receiver));
		//
		////				StiffnessDistribution dist = calc.calcStiffnessDistribution(sects[i], sects[j]);
		////
		////				GraphWidget graph = new GraphWidget();
		////				graph.getPlotPrefs().setBackgroundColor(Color.WHITE);
		////				GraphWindow gw = new GraphWindow(graph);
		////				gw.setDefaultCloseOperation(GraphWindow.EXIT_ON_CLOSE);
		////				LogDistributionPlot plot = calc.plotDistributionHistograms(dist, StiffnessType.CFF);
		////				plot.plotInGW(gw);
		//			}
		//		}

		//		AggregatedStiffnessCalculator aggCalc = new AggregatedStiffnessCalculator(StiffnessType.CFF, calc, true,
		//				AggregationMethod.SUM, AggregationMethod.SUM, AggregationMethod.SUM, AggregationMethod.SUM);
		//		List<? extends FaultSection> subSects = calc.getSubSects();
		//		List<FaultSection> sources = Lists.newArrayList(
		//				subSects.get(516),
		//				subSects.get(515),
		//				subSects.get(514),
		//				subSects.get(513),
		//				subSects.get(512),
		//				subSects.get(511),
		//				subSects.get(522)
		//		);
		//		List<FaultSection> receivers = Lists.newArrayList(
		//				subSects.get(521)
		//
		//		);
		//
		//		System.out.println(aggCalc.calc(sources, receivers));

		AggregatedStiffnessCalculator aggCalc = new AggregatedStiffnessCalculator(StiffnessType.CFF, calc, false,
				//				AggregationMethod.MAX, AggregationMethod.MAX);
				AggregationMethod.SUM, AggregationMethod.SUM);
		List<? extends FaultSection> subSects = calc.getSubSects();
		FaultSection source = subSects.get(1398);
		List<FaultSection> receivers = Lists.newArrayList(
				subSects.get(1399),
				subSects.get(324),
				subSects.get(1979)
				);

		for (FaultSection receiver : receivers) {
			System.out.println(source.getSectionId()+"=>"+receiver.getSectionId()+": "+aggCalc.calc(source, receiver));
		}


		//		calc.writeCacheFile(new File("/tmp/stiffness_cache_test.csv"), StiffnessType.CFF);
		//		File rupSetsDir = new File("/home/kevin/OpenSHA/UCERF4/rup_sets");
		//		File rupSetFile = new File(rupSetsDir, "fm3_1_ucerf3.zip");
		//		List<? extends FaultSection> subSects = FaultSystemIO.loadRupSet(rupSetFile).getFaultSectionDataList();
		//		SubSectStiffnessCalculator calc = new SubSectStiffnessCalculator(
		//				subSects, 2d, 3e4, 3e4, 0.5);
		//		StiffnessType type = StiffnessType.CFF;
		//		calc.loadCacheFile(new File(rupSetsDir, "cff_cache_2606sects_2km_lambda30000_mu30000_coeff0.5.csv"), type);
		//		int numMedianPositive = 0;
		//		int numSumPositive = 0;
		//		int totalNum = 0;
		//		int numMedPosSumNeg = 0;
		//		int numSumPosMedNeg = 0;
		//		for (int i=0; i<subSects.size(); i++) {
		//			for (int j=0; j<subSects.size(); j++) {
		//				if (i == j)
		//					continue;
		//				if (calc.cache[i] == null || calc.cache[i][j] == null)
		//					continue;
		//				StiffnessResult result = calc.cache[i][j][type.arrayIndex];
		//				if (result.median > 0)
		//					numMedianPositive++;
		//				if (result.sum > 0)
		//					numSumPositive++;
		//				if (result.median > 0 && result.sum < 0)
		//					numMedPosSumNeg++;
		//				if (result.median < 0 && result.sum > 0)
		//					numSumPosMedNeg++;
		//				totalNum++;
		//			}
		//		}
		//		System.out.println("Median positive:\t"+getFractStr(numMedianPositive, totalNum));
		//		System.out.println("Sum positive:\t"+getFractStr(numSumPositive, totalNum));
		//		System.out.println("Median positive, sum negative:\t"+getFractStr(numMedPosSumNeg, totalNum));
		//		System.out.println("Sum positive, median negative:\t"+getFractStr(numSumPosMedNeg, totalNum));
	}

	private static DecimalFormat pDF = new DecimalFormat("0.0%");
	private static String getFractStr(int num, int total) {
		return pDF.format((double)num/(double)total)+"\t("+num+"/"+total+")";
	}

}
