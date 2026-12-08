package org.opensha.sha.earthquake.rupForecastImpl.nshm27.util;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.ToDoubleFunction;

import org.opensha.commons.data.function.ArbDiscrEmpiricalDistFunc;
import org.opensha.commons.data.function.EvenlyDiscretizedFunc;
import org.opensha.commons.data.function.LightFixedXFunc;
import org.opensha.commons.data.sampling.PointSet;
import org.opensha.commons.data.sampling.generator.OwenScrambledSobolPointSetGenerator;
import org.opensha.commons.data.uncertainty.UncertainArbDiscFunc;
import org.opensha.commons.data.uncertainty.UncertainBoundedIncrMagFreqDist;
import org.opensha.commons.data.uncertainty.UncertaintyBoundType;
import org.opensha.commons.data.xyz.GriddedGeoDataSet;
import org.opensha.commons.geo.Region;
import org.opensha.sha.earthquake.nshmp.seismicity.SeismicityRateFileLoader.PureGR;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_DeclusteringAlgorithms;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_SeisBValueMethod;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_SeisRateModelEpoch;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_SeisRateModelEpochCatalog;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_SeisRateModelSamples;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_SeisSmoothingAlgorithms;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_VolcanicSeisRateModel;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_RegionLoader.NSHM27_SeismicityRegions;
import org.opensha.sha.magdist.IncrementalMagFreqDist;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Preconditions;

/** Observed rate summaries from the joint epoch, b-method, and rate-pair distributions. */
public final class NSHM27_ObservedMFDs {
	public static final int DEFAULT_TOTAL_SAMPLES = 1 << 16;
	private static final long TOTAL_SAMPLE_SEED = 271027L;
	private static final double LOG_10 = Math.log(10d);

	/** Means and pointwise 95% intervals, expanded to include the mean if needed for plotting. */
	public record Summary(UncertainBoundedIncrMagFreqDist incremental, UncertainArbDiscFunc cumulative) {}

	private record RateBlock(NSHM27_SeisRateModelEpoch epoch, List<PureGR> pairs) {}

	/**
	 * Bin rates for a finite GR, normalized on the bins from the reference magnitude to the cutoff.
	 * For volcanic samples the lower cutoff and reference magnitude are the same.
	 */
	private record RateShape(double firstRate, double logRatio, int minIndex, int maxIndex) {
		private double incremental(int index) {
			if (index < minIndex || index > maxIndex)
				return 0d;
			return firstRate * Math.exp(logRatio * (index - minIndex));
		}

		private double cumulative(int index) {
			int start = Math.max(index, minIndex);
			return start > maxIndex ? 0d : incremental(start) * geometricSum(logRatio, maxIndex - start + 1);
		}
	}

	private final NSHM27_SeismicityRegions region;
	private final EvenlyDiscretizedFunc refMFD;
	private final ToDoubleFunction<TectonicRegionType> maxMag;
	private final List<NSHM27_SeisBValueMethod> methods;
	private final double methodWeightSum;
	private final Map<TectonicRegionType, Summary> trtSummaries = new EnumMap<>(TectonicRegionType.class);
	private final Map<TectonicRegionType, Map<NSHM27_SeisBValueMethod, List<RateBlock>>> trtBlocks =
			new EnumMap<>(TectonicRegionType.class);
	private double[] volcanicRates;

	/** The supplied cutoff is the upper magnitude (a bin edge or center) for each non-volcanic TRT. */
	public NSHM27_ObservedMFDs(NSHM27_SeismicityRegions region, EvenlyDiscretizedFunc refMFD,
			ToDoubleFunction<TectonicRegionType> maxMag) {
		this.region = region;
		this.refMFD = refMFD;
		this.maxMag = maxMag;
		methods = new ArrayList<>();
		double weightSum = 0d;
		for (NSHM27_SeisBValueMethod method : NSHM27_SeisBValueMethod.values()) {
			if (method.getNodeWeight() > 0d) {
				methods.add(method);
				weightSum += method.getNodeWeight();
			}
		}
		Preconditions.checkState(weightSum > 0d);
		methodWeightSum = weightSum;
	}

	public Summary summarizeUnion() {
		return summarizeGR(loadBlocks(null), refMFD.getMaxX());
	}

	public Summary summarizeTRT(TectonicRegionType trt) throws IOException {
		return summarizeTRT(trt, 1d);
	}

	public Summary summarizeTRT(TectonicRegionType trt, double mapFraction) throws IOException {
		Preconditions.checkArgument(Double.isFinite(mapFraction) && mapFraction >= 0d && mapFraction <= 1d);
		Summary full = trtSummaries.get(trt);
		if (full == null) {
			if (trt == TectonicRegionType.VOLCANIC) {
				double[] rates = volcanicRates();
				RateShape[] shapes = new RateShape[rates.length];
				double[] weights = new double[rates.length];
				for (int i = 0; i < rates.length; i++) {
					shapes[i] = volcanicShape(rates[i]);
					weights[i] = 1d / rates.length;
				}
				full = summarize(shapes, weights);
			} else {
				full = summarizeGR(blocksForTRT(trt), maxMag.applyAsDouble(trt));
			}
			trtSummaries.put(trt, full);
		}
		IncrementalMagFreqDist mean = emptyMFD();
		IncrementalMagFreqDist lower = emptyMFD();
		IncrementalMagFreqDist upper = emptyMFD();
		EvenlyDiscretizedFunc cmlLower = lower.getCumRateDistWithOffset();
		EvenlyDiscretizedFunc cmlUpper = upper.getCumRateDistWithOffset();
		for (int m = 0; m < mean.size(); m++) {
			mean.set(m, full.incremental.getY(m) * mapFraction);
			lower.set(m, full.incremental.getLower().getY(m) * mapFraction);
			upper.set(m, full.incremental.getUpper().getY(m) * mapFraction);
			cmlLower.set(m, full.cumulative.getLower().getY(m) * mapFraction);
			cmlUpper.set(m, full.cumulative.getUpper().getY(m) * mapFraction);
		}
		return summary(mean, lower, upper, cmlLower, cmlUpper);
	}

	/** Average-PDF mass in the target polygon, conditional on the TRT. */
	public Map<TectonicRegionType, Double> mapFractions(Region map) throws IOException {
		Map<TectonicRegionType, Double> fractions = new EnumMap<>(TectonicRegionType.class);
		NSHM27_DeclusteringAlgorithms decluster = NSHM27_DeclusteringAlgorithms.AVERAGE;
		NSHM27_SeisSmoothingAlgorithms smooth = NSHM27_SeisSmoothingAlgorithms.AVERAGE;
		for (TectonicRegionType trt : NSHM27_RegionLoader.getTRTs(region)) {
			GriddedGeoDataSet pdf = switch (trt) {
				case VOLCANIC -> NSHM27_SeisPDF_Loader.loadVolcanic(region);
				case SUBDUCTION_SLAB -> NSHM27_SeisPDF_Loader.load3D(region, trt, decluster, smooth).sum2D();
				default -> NSHM27_SeisPDF_Loader.load2D(region, trt, decluster, smooth);
			};
			double fraction = 0d;
			for (int i = 0; i < pdf.size(); i++)
				if (map.contains(pdf.getLocation(i)))
					fraction += pdf.get(i);
			Preconditions.checkState(fraction >= 0d && fraction <= 1d + 1e-7, "Invalid PDF mass: %s", fraction);
			fractions.put(trt, Math.min(fraction, 1d));
		}
		return fractions;
	}

	/** Sums jointly sampled TRT rates. Null fractions select the full seismicity region. */
	public Summary summarizeTotal(Map<TectonicRegionType, Double> fractions, int sampleCount) throws IOException {
		Preconditions.checkArgument(sampleCount > 0);
		TectonicRegionType[] trts = NSHM27_RegionLoader.getTRTs(region);
		double[] scales = new double[trts.length];
		IncrementalMagFreqDist mean = emptyMFD();
		int dimensions = 1;
		for (int t = 0; t < trts.length; t++) {
			TectonicRegionType trt = trts[t];
			scales[t] = fractions == null ? 1d : Preconditions.checkNotNull(fractions.get(trt));
			Summary marginal = summarizeTRT(trt, scales[t]);
			for (int m = 0; m < mean.size(); m++)
				mean.add(m, marginal.incremental.getY(m));
			dimensions += trt == TectonicRegionType.VOLCANIC ? 1 : 2;
		}

		PointSet points = new OwenScrambledSobolPointSetGenerator(new Random(TOTAL_SAMPLE_SEED))
				.generate(sampleCount, dimensions);
		RateShape[][] joint = new RateShape[trts.length][sampleCount];
		for (int i = 0; i < sampleCount; i++) {
			NSHM27_SeisBValueMethod method = selectMethod(points.get(i, 0));
			int dim = 1;
			for (int t = 0; t < trts.length; t++) {
				TectonicRegionType trt = trts[t];
				if (trt == TectonicRegionType.VOLCANIC) {
					double[] rates = volcanicRates();
					joint[t][i] = volcanicShape(rates[(int) (points.get(i, dim++) * rates.length)]);
				} else {
					List<RateBlock> blocks = blocksForTRT(trt).get(method);
					RateBlock block = selectEpoch(blocks, points.get(i, dim++));
					List<PureGR> pairs = block.pairs;
					PureGR pair = pairs.get((int) (points.get(i, dim++) * pairs.size()));
					joint[t][i] = grShape(pair, maxMag.applyAsDouble(trt));
				}
			}
		}
		IncrementalMagFreqDist lower = emptyMFD();
		IncrementalMagFreqDist upper = emptyMFD();
		EvenlyDiscretizedFunc cmlLower = lower.getCumRateDistWithOffset();
		EvenlyDiscretizedFunc cmlUpper = upper.getCumRateDistWithOffset();
		double[] incremental = new double[sampleCount];
		double[] cumulative = new double[sampleCount];
		for (int m = 0; m < mean.size(); m++) {
			for (int i = 0; i < sampleCount; i++) {
				double incr = 0d;
				double cml = 0d;
				for (int t = 0; t < trts.length; t++) {
					incr += scales[t] * joint[t][i].incremental(m);
					cml += scales[t] * joint[t][i].cumulative(m);
				}
				incremental[i] = incr;
				cumulative[i] = cml;
			}
			setBounds(m, incremental, null, lower, upper);
			setBounds(m, cumulative, null, cmlLower, cmlUpper);
		}
		return summary(mean, lower, upper, cmlLower, cmlUpper);
	}

	private NSHM27_SeisBValueMethod selectMethod(double p) {
		double target = p * methodWeightSum;
		for (NSHM27_SeisBValueMethod method : methods) {
			target -= method.getNodeWeight();
			if (target < 0d)
				return method;
		}
		return methods.get(methods.size() - 1);
	}

	private static RateBlock selectEpoch(List<RateBlock> blocks, double p) {
		for (RateBlock block : blocks) {
			p -= block.epoch.getNodeWeight();
			if (p < 0d)
				return block;
		}
		return blocks.get(blocks.size() - 1);
	}

	private Map<NSHM27_SeisBValueMethod, List<RateBlock>> blocksForTRT(TectonicRegionType trt) {
		return trtBlocks.computeIfAbsent(trt, this::loadBlocks);
	}

	private Map<NSHM27_SeisBValueMethod, List<RateBlock>> loadBlocks(TectonicRegionType trt) {
		NSHM27_SeisRateModelEpochCatalog catalog = trt == null
				? NSHM27_SeisRateModelEpochCatalog.loadUnion(region) : NSHM27_SeisRateModelEpochCatalog.load(region, trt);
		Map<NSHM27_SeisBValueMethod, List<RateBlock>> result = new EnumMap<>(NSHM27_SeisBValueMethod.class);
		for (NSHM27_SeisBValueMethod method : methods) {
			List<RateBlock> blocks = new ArrayList<>();
			for (NSHM27_SeisRateModelEpoch epoch : catalog.getEpochs())
				if (epoch.getNodeWeight() > 0d)
					blocks.add(new RateBlock(epoch, NSHM27_SeisRateModelSamples.loadSortedSamples(
							region, trt, method, epoch)));
			result.put(method, blocks);
		}
		return result;
	}

	private double[] volcanicRates() throws IOException {
		if (volcanicRates == null) {
			volcanicRates = NSHM27_VolcanicSeisRateModel.loadRates(region);
			Preconditions.checkState(volcanicRates.length > 0);
			Arrays.sort(volcanicRates);
		}
		return volcanicRates;
	}

	private Summary summarizeGR(Map<NSHM27_SeisBValueMethod, List<RateBlock>> blocksByMethod, double mMax) {
		int size = 0;
		for (List<RateBlock> blocks : blocksByMethod.values())
			for (RateBlock block : blocks)
				size += block.pairs.size();
		RateShape[] shapes = new RateShape[size];
		double[] weights = new double[size];
		int i = 0;
		for (NSHM27_SeisBValueMethod method : methods) {
			for (RateBlock block : blocksByMethod.get(method)) {
				double weight = method.getNodeWeight() * block.epoch.getNodeWeight() / block.pairs.size();
				for (PureGR pair : block.pairs) {
					shapes[i] = grShape(pair, mMax);
					weights[i++] = weight;
				}
			}
		}
		return summarize(shapes, weights);
	}

	private RateShape grShape(PureGR pair, double mMax) {
		Preconditions.checkArgument(mMax - 0.001 < refMFD.getMaxX() + 0.5 * refMFD.getDelta());
		int normIndex = refMFD.getClosestXIndex(pair.M1 + 0.001);
		int upperIndex = refMFD.getClosestXIndex(mMax - 0.001);
		return rateShape(pair.rateAboveM1, pair.b, 0, upperIndex, normIndex);
	}

	private RateShape volcanicShape(double rate) {
		Preconditions.checkArgument(refMFD.hasX(NSHM27_VolcanicSeisRateModel.M_MIN)
				&& refMFD.hasX(NSHM27_VolcanicSeisRateModel.M_MAX));
		int lower = refMFD.getClosestXIndex(NSHM27_VolcanicSeisRateModel.M_MIN);
		int upper = refMFD.getClosestXIndex(NSHM27_VolcanicSeisRateModel.M_MAX);
		return rateShape(rate, NSHM27_VolcanicSeisRateModel.GR_B, lower, upper, lower);
	}

	private RateShape rateShape(double rate, double b, int lower, int upper, int normIndex) {
		Preconditions.checkState(Double.isFinite(rate) && rate >= 0d && normIndex <= upper);
		double logRatio = -LOG_10 * b * refMFD.getDelta();
		double first = rate * Math.exp(logRatio * (lower - normIndex))
				/ geometricSum(logRatio, upper - normIndex + 1);
		return new RateShape(first, logRatio, lower, upper);
	}

	private static double geometricSum(double logRatio, int count) {
		return logRatio == 0d ? count : Math.expm1(logRatio * count) / Math.expm1(logRatio);
	}

	private Summary summarize(RateShape[] shapes, double[] weights) {
		IncrementalMagFreqDist mean = emptyMFD();
		IncrementalMagFreqDist lower = emptyMFD();
		IncrementalMagFreqDist upper = emptyMFD();
		EvenlyDiscretizedFunc cmlLower = lower.getCumRateDistWithOffset();
		EvenlyDiscretizedFunc cmlUpper = upper.getCumRateDistWithOffset();
		double[] incremental = new double[shapes.length];
		double[] cumulative = new double[shapes.length];
		double totalWeight = Arrays.stream(weights).sum();
		Preconditions.checkState(totalWeight > 0d);
		for (int m = 0; m < mean.size(); m++) {
			double sum = 0d;
			for (int i = 0; i < shapes.length; i++) {
				incremental[i] = shapes[i].incremental(m);
				cumulative[i] = shapes[i].cumulative(m);
				sum = Math.fma(weights[i], incremental[i], sum);
			}
			mean.set(m, sum / totalWeight);
			setBounds(m, incremental, weights, lower, upper);
			setBounds(m, cumulative, weights, cmlLower, cmlUpper);
		}
		return summary(mean, lower, upper, cmlLower, cmlUpper);
	}

	private static void setBounds(int index, double[] values, double[] weights,
			EvenlyDiscretizedFunc lower, EvenlyDiscretizedFunc upper) {
		boolean constant = true;
		for (int i = 1; i < values.length && constant; i++)
			constant = values[i] == values[0];
		double lo = values[0];
		double hi = values[0];
		if (!constant) {
			LightFixedXFunc cdf = ArbDiscrEmpiricalDistFunc.calcQuickNormCDF(values, weights);
			lo = cdf.size() == 1 ? cdf.getX(0) : ArbDiscrEmpiricalDistFunc.calcFractileFromNormCDF(cdf, 0.025);
			hi = cdf.size() == 1 ? cdf.getX(0) : ArbDiscrEmpiricalDistFunc.calcFractileFromNormCDF(cdf, 0.975);
		}
		lower.set(index, lo);
		upper.set(index, hi);
	}

	private IncrementalMagFreqDist emptyMFD() {
		return new IncrementalMagFreqDist(refMFD.getMinX(), refMFD.size(), refMFD.getDelta());
	}

	private static Summary summary(IncrementalMagFreqDist mean, IncrementalMagFreqDist lower,
			IncrementalMagFreqDist upper, EvenlyDiscretizedFunc cmlLower, EvenlyDiscretizedFunc cmlUpper) {
		EvenlyDiscretizedFunc cmlMean = mean.getCumRateDistWithOffset();
		// Bounded plot functions require their central curve to be inside the band.
		for (int m = 0; m < mean.size(); m++) {
			lower.set(m, Math.min(lower.getY(m), mean.getY(m)));
			upper.set(m, Math.max(upper.getY(m), mean.getY(m)));
			cmlLower.set(m, Math.min(cmlLower.getY(m), cmlMean.getY(m)));
			cmlUpper.set(m, Math.max(cmlUpper.getY(m), cmlMean.getY(m)));
		}
		return new Summary(new UncertainBoundedIncrMagFreqDist(mean, lower, upper, UncertaintyBoundType.CONF_95),
				new UncertainArbDiscFunc(cmlMean, cmlLower, cmlUpper, UncertaintyBoundType.CONF_95));
	}
}
