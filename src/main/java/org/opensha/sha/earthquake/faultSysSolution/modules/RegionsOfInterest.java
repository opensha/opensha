package org.opensha.sha.earthquake.faultSysSolution.modules;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.opensha.commons.data.function.DiscretizedFunc;
import org.opensha.commons.data.function.EvenlyDiscretizedFunc;
import org.opensha.commons.data.uncertainty.UncertainArbDiscFunc;
import org.opensha.commons.data.uncertainty.UncertainBoundedIncrMagFreqDist;
import org.opensha.commons.data.uncertainty.UncertaintyBoundType;
import org.opensha.commons.geo.Region;
import org.opensha.commons.geo.json.Feature;
import org.opensha.commons.geo.json.FeatureCollection;
import org.opensha.commons.geo.json.FeatureCollection.FeatureCollectionAdapter;
import org.opensha.commons.geo.json.FeatureProperties;
import org.opensha.commons.util.modules.AverageableModule;
import org.opensha.commons.util.modules.helpers.JSON_TypeAdapterBackedModule;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemRupSet;
import org.opensha.sha.earthquake.faultSysSolution.util.MergedSolutionCreator.MergedRupSetMappings;
import org.opensha.sha.magdist.IncrementalMagFreqDist;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Objects;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.google.gson.GsonBuilder;

/**
 * Regions of interest, useful to view things like MFDs in particular regions that aren't explicitly constrained.
 * 
 * @author kevin
 *
 */
public class RegionsOfInterest implements JSON_TypeAdapterBackedModule<FeatureCollection>,
BranchAverageableModule<RegionsOfInterest>, MergeableRuptureModule<RegionsOfInterest> {
	
	private List<Region> regions;
	private List<IncrementalMagFreqDist> regionalMFDs;
	private List<TectonicRegionType> regionalTRTs;
	private List<UncertainArbDiscFunc> cumulativeMFDs;

	@SuppressWarnings("unused") // for deserialization
	private RegionsOfInterest() {}
	
	public RegionsOfInterest(Region... regions) {
		this(List.of(regions));
	}
	
	public RegionsOfInterest(List<Region> regions) {
		this(regions, null);
	}
	
	public RegionsOfInterest(List<Region> regions, List<IncrementalMagFreqDist> regionalMFDs) {
		this(regions, regionalMFDs, null);
	}
	
	public RegionsOfInterest(List<Region> regions, List<IncrementalMagFreqDist> regionalMFDs, List<TectonicRegionType> regionalTRTs) {
		this(regions, regionalMFDs, regionalTRTs, null);
	}

	/**
	 * Explicit cumulative bounds may be supplied for any entry with an incremental MFD.
	 * Their cumulative mean is derived from the corresponding incremental mean.
	 */
	public RegionsOfInterest(List<Region> regions, List<IncrementalMagFreqDist> regionalMFDs,
			List<TectonicRegionType> regionalTRTs, List<UncertainArbDiscFunc> cumulativeMFDs) {
		Preconditions.checkState(!regions.isEmpty(), "Must supply at least 1 region");
		this.regions = regions;
		Preconditions.checkState(regionalMFDs == null || regionalMFDs.size() == regions.size(),
				"If regional MFDs are supplied, there must be exactly one for each region");
		this.regionalMFDs = regionalMFDs;
		Preconditions.checkState(regionalTRTs == null || regionalTRTs.size() == regions.size(),
				"If regional TRTs are supplied, there must be exactly one for each region");
		this.regionalTRTs = regionalTRTs;
		if (cumulativeMFDs != null) {
			Preconditions.checkArgument(cumulativeMFDs.size() == regions.size());
			for (int i = 0; i < cumulativeMFDs.size(); i++) {
				UncertainArbDiscFunc cumulative = cumulativeMFDs.get(i);
				if (cumulative != null) {
					Preconditions.checkArgument(regionalMFDs != null && regionalMFDs.get(i) != null);
					Preconditions.checkArgument(sameCurve(regionalMFDs.get(i).getCumRateDistWithOffset(), cumulative),
							"Cumulative mean differs from incremental mean at ROI %s", i);
				}
			}
		}
		this.cumulativeMFDs = cumulativeMFDs;
	}

	@Override
	public String getFileName() {
		return "regions_of_interest.json";
	}

	@Override
	public String getName() {
		return "Regions of Interest";
	}

	@Override
	public Type getType() {
		return FeatureCollection.class;
	}
	
	public static final String MFD_PROPERTY_NAME = "MFD";
	public static final String TRT_PROPERTY_NAME = "TectonicRegionType";
	private static final String CUMULATIVE_MFD_PROPERTY_NAME = "CumulativeMFD";

	private static boolean sameCurve(DiscretizedFunc first, DiscretizedFunc second) {
		if (first.size() != second.size())
			return false;
		for (int i = 0; i < first.size(); i++)
			if ((float) first.getX(i) != (float) second.getX(i) || (float) first.getY(i) != (float) second.getY(i))
				return false;
		return true;
	}

	private static boolean sameCumulativeBounds(UncertainArbDiscFunc first, UncertainArbDiscFunc second) {
		return second != null && sameCurve(first, second)
				&& sameCurve(first.getLower(), second.getLower()) && sameCurve(first.getUpper(), second.getUpper())
				&& first.getBoundType() == second.getBoundType() && Objects.equal(first.getBoundName(), second.getBoundName());
	}

	private static List<Double> rates(DiscretizedFunc curve) {
		List<Double> rates = new ArrayList<>(curve.size());
		for (int i = 0; i < curve.size(); i++)
			rates.add(curve.getY(i));
		return rates;
	}

	private static UncertainArbDiscFunc readCumulative(IncrementalMagFreqDist mfd, FeatureProperties props) {
		EvenlyDiscretizedFunc mean = mfd.getCumRateDistWithOffset();
		EvenlyDiscretizedFunc lower = mean.deepClone();
		EvenlyDiscretizedFunc upper = mean.deepClone();
		double[] lowerRates = props.getDoubleArray("lower");
		double[] upperRates = props.getDoubleArray("upper");
		Preconditions.checkState(lowerRates != null && upperRates != null
				&& lowerRates.length == mean.size() && upperRates.length == mean.size());
		for (int i = 0; i < mean.size(); i++) {
			lower.set(i, lowerRates[i]);
			upper.set(i, upperRates[i]);
		}
		String type = props.getString("boundType", null);
		UncertainArbDiscFunc result = new UncertainArbDiscFunc(mean, lower, upper,
				type == null ? null : UncertaintyBoundType.valueOf(type));
		result.setBoundName(props.getString("name", null));
		return result;
	}

	@Override
	public FeatureCollection get() {
		List<Feature> features = new ArrayList<>();
		for (int i=0; i<regions.size(); i++) {
			Region region = regions.get(i);
			Feature feature = region.toFeature();
			if (regionalMFDs != null) {
				IncrementalMagFreqDist mfd = regionalMFDs.get(i);
				if (mfd != null)
					feature.properties.set(MFD_PROPERTY_NAME, mfd);
			}
			if (cumulativeMFDs != null && cumulativeMFDs.get(i) != null) {
				UncertainArbDiscFunc cumulative = cumulativeMFDs.get(i);
				FeatureProperties bounds = new FeatureProperties();
				bounds.set("lower", rates(cumulative.getLower()));
				bounds.set("upper", rates(cumulative.getUpper()));
				bounds.set("name", cumulative.getBoundName());
				if (cumulative.getBoundType() != null)
					bounds.set("boundType", cumulative.getBoundType().name());
				feature.properties.set(CUMULATIVE_MFD_PROPERTY_NAME, bounds);
			}
			if (regionalTRTs != null) {
				TectonicRegionType trt = regionalTRTs.get(i);
				if (trt != null)
					feature.properties.set(TRT_PROPERTY_NAME, trt.name());
			}
			features.add(feature);
		}
		return new FeatureCollection(features);
	}

	@Override
	public void set(FeatureCollection features) {
		Preconditions.checkState(!features.features.isEmpty(), "Must supply at least 1 region");
		regions = new ArrayList<>();
		regionalMFDs = null;
		regionalTRTs = null;
		cumulativeMFDs = null;
		for (Feature feature : features) {
			Region region = Region.fromFeature(feature);
			IncrementalMagFreqDist mfd = feature.properties.get(MFD_PROPERTY_NAME, null);
			if (mfd != null) {
				if (regionalMFDs == null)
					regionalMFDs = new ArrayList<>();
				while (regionalMFDs.size() < regions.size())
					regionalMFDs.add(null);
				regionalMFDs.add(mfd);
			}
			FeatureProperties bounds = feature.properties.getProperties(CUMULATIVE_MFD_PROPERTY_NAME);
			if (bounds != null) {
				Preconditions.checkNotNull(mfd, "Cumulative bounds require an incremental MFD");
				if (cumulativeMFDs == null)
					cumulativeMFDs = new ArrayList<>();
				while (cumulativeMFDs.size() < regions.size())
					cumulativeMFDs.add(null);
				cumulativeMFDs.add(readCumulative(mfd, bounds));
			}
			String trtName = feature.properties.getString(TRT_PROPERTY_NAME, null);
			if (trtName != null) {
				TectonicRegionType trt = TectonicRegionType.valueOf(trtName);
				if (regionalTRTs == null)
					regionalTRTs = new ArrayList<>();
				while (regionalTRTs.size() < regions.size())
					regionalTRTs.add(null);
				regionalTRTs.add(trt);
			}
			regions.add(region);
		}
		if (regionalMFDs != null)
			while (regionalMFDs.size() < regions.size())
				regionalMFDs.add(null);
		if (regionalTRTs != null)
			while (regionalTRTs.size() < regions.size())
				regionalTRTs.add(null);
		if (cumulativeMFDs != null)
			while (cumulativeMFDs.size() < regions.size())
				cumulativeMFDs.add(null);
	}

	@Override
	public void registerTypeAdapters(GsonBuilder builder) {
		builder.registerTypeAdapter(getType(), new FeatureCollectionAdapter());
	}
	
	/**
	 * @return immutable view of regions
	 */
	public List<Region> getRegions() {
		return ImmutableList.copyOf(regions);
	}
	
	/**
	 * @return immutable view of MFDs if they exist, or null
	 */
	public List<IncrementalMagFreqDist> getMFDs() {
		return regionalMFDs == null ? null : Collections.unmodifiableList(regionalMFDs);
	}

	/** @return explicit cumulative summaries, or null if none are available */
	public List<UncertainArbDiscFunc> getCumulativeMFDs() {
		return cumulativeMFDs == null ? null : Collections.unmodifiableList(cumulativeMFDs);
	}
	
	/**
	 * @return immutable view of TRTs if they exist, or null
	 */
	public List<TectonicRegionType> getTRTs() {
		return regionalTRTs == null ? null : Collections.unmodifiableList(regionalTRTs);
	}

	@Override
	public AveragingAccumulator<RegionsOfInterest> averagingAccumulator() {
		
		return new AveragingAccumulator<>() {
			
			private List<Region> regions;
			private List<IncrementalMagFreqDist> regionalMFDs;
			private List<String> mfdNames;
			private List<String> mfdBoundNames;
			private List<TectonicRegionType> regionalTRTs;
			private List<UncertainArbDiscFunc> commonCumulativeMFDs;
			private double weightSum = 0d;
			
			@Override
			public Class<RegionsOfInterest> getType() {
				return RegionsOfInterest.class;
			}

			@Override
			public void process(RegionsOfInterest module, double relWeight) {
				Preconditions.checkState(regions == null || regions.size() == module.regions.size());
				if (relWeight > 0d) {
					if (weightSum == 0d) {
						if (module.cumulativeMFDs != null)
							commonCumulativeMFDs = new ArrayList<>(module.cumulativeMFDs);
					} else if (commonCumulativeMFDs != null) {
						if (module.cumulativeMFDs == null) {
							commonCumulativeMFDs = null;
						} else {
							for (int i = 0; i < commonCumulativeMFDs.size(); i++) {
								UncertainArbDiscFunc first = commonCumulativeMFDs.get(i);
								if (first != null && !sameCumulativeBounds(first, module.cumulativeMFDs.get(i)))
									commonCumulativeMFDs.set(i, null);
							}
						}
					}
				}
				if (regions == null) {
					regions = new ArrayList<>(module.regions);
					if (module.regionalMFDs != null) {
						regionalMFDs = new ArrayList<>();
						mfdNames = new ArrayList<>();
						mfdBoundNames = new ArrayList<>();
						for (IncrementalMagFreqDist mfd : module.regionalMFDs) {
							if (mfd == null || relWeight == 0d) {
								regionalMFDs.add(null);
								mfdNames.add(null);
								mfdBoundNames.add(null);
							} else {
								regionalMFDs.add(InversionTargetMFDs.Precomputed.buildSameSize(mfd));
								if (mfd.getName() != null && !mfd.getName().isBlank() && !mfd.getName().equals(mfd.getDefaultName()))
									mfdNames.add(mfd.getName());
								else
									mfdNames.add(null);
								if (mfd instanceof UncertainBoundedIncrMagFreqDist) {
									UncertainBoundedIncrMagFreqDist bounded = (UncertainBoundedIncrMagFreqDist)mfd;
									String boundName = bounded.getBoundName();
									if (boundName != null && !boundName.isBlank() && !boundName.equals(bounded.getDefaultBoundName()))
										mfdBoundNames.add(boundName);
									else
										mfdBoundNames.add(null);
								} else {
									mfdBoundNames.add(null);
								}
							}
						}
					} else {
						regionalMFDs = null;
					}
					if (module.regionalTRTs != null) {
						regionalTRTs = new ArrayList<>();
						for (TectonicRegionType trt : module.regionalTRTs)
							regionalTRTs.add(trt);
						Preconditions.checkState(regionalTRTs.size() == regions.size(),
								"Region has %s regions but TRTs list has only %s", regions.size(), regionalTRTs.size());
					} else {
						regionalTRTs = null;
					}
				}
				if (regionalMFDs != null)
					if (module.regionalMFDs == null)
						regionalMFDs = null;
				if (regionalTRTs != null)
					if (module.regionalTRTs == null)
						regionalTRTs = null;
				for (int r=0; r<regions.size(); r++) {
					Preconditions.checkState(regions.get(r).equalsRegion(module.regions.get(r)));
					if (regionalMFDs != null) {
						if (module.regionalMFDs == null) {
							System.err.println("ROI-Average: encountered an ROI w/o MFDs, clearing all");
							regionalMFDs = null;
						} else {
							IncrementalMagFreqDist mfd = module.regionalMFDs.get(r);
							IncrementalMagFreqDist runningMFD = regionalMFDs.get(r);
							if (mfd == null) {
								if (runningMFD != null)
									System.err.println("ROI-Average: encountered an ROI w/o MFD for region "+r+", clearing");
								regionalMFDs.set(r, null);
							} else if (runningMFD != null) {
								regionalMFDs.set(r, InversionTargetMFDs.Precomputed.averageInWeighted(
										runningMFD, mfd, "Regional MFD", relWeight));
								if (mfdNames.get(r) != null && !mfdNames.get(r).equals(mfd.getName())) {
									System.err.println("ROI-Average: MFD name mismatch, clearing MFD for region "+r+": '"
											+mfdNames.get(r)+"' != '"+mfd.getName()+"'");
									mfdNames.set(r, null);
								}
								if (mfdBoundNames.get(r) != null && mfd instanceof UncertainBoundedIncrMagFreqDist
										&& !mfdBoundNames.get(r).equals(((UncertainBoundedIncrMagFreqDist)mfd).getBoundName())) {
									System.err.println("ROI-Average: MFD bound name mismatch, clearing MFD for region "+r+": '"
											+mfdBoundNames.get(r)+"' != '"+((UncertainBoundedIncrMagFreqDist)mfd).getBoundName()+"'");
									mfdBoundNames.set(r, null);
								}
							}
						}
					}
					if (regionalTRTs != null) {
						if (module.regionalTRTs == null) {
							regionalTRTs = null;
						} else {
							TectonicRegionType prevTRT = regionalTRTs.get(r);
							TectonicRegionType newTRT = module.regionalTRTs.get(r);
							if (!Objects.equal(prevTRT, newTRT))
								regionalTRTs.set(r, null);
						}
					}
				}
				weightSum += relWeight;
			}

			@Override
			public RegionsOfInterest getAverage() {
				boolean hasNonNullMFD = false;
				if (regionalMFDs != null)
					for (IncrementalMagFreqDist mfd : regionalMFDs)
						hasNonNullMFD |= mfd != null;
				if (hasNonNullMFD) {
					for (int r=0; r<regionalMFDs.size(); r++) {
						IncrementalMagFreqDist mfd = regionalMFDs.get(r);
						if (mfd != null) {
							if (mfdNames.get(r) != null)
								mfd.setName(mfdNames.get(r));
							if (mfdBoundNames.get(r) != null && mfd instanceof UncertainBoundedIncrMagFreqDist)
								((UncertainBoundedIncrMagFreqDist)mfd).setBoundName(mfdBoundNames.get(r));
							InversionTargetMFDs.Precomputed.scaleToTotWeight(mfd, weightSum);
						}
					}
				} else {
					regionalMFDs = null;
				}
				boolean hasNonNullTRT = false;
				if (regionalTRTs != null)
					for (TectonicRegionType trt : regionalTRTs)
						hasNonNullTRT |= trt != null;
				if (!hasNonNullTRT)
					regionalTRTs = null;
				// These are reference curves. Averaging different percentile curves would not pool their samples.
				if (commonCumulativeMFDs != null) {
					for (int i = 0; i < commonCumulativeMFDs.size(); i++) {
						UncertainArbDiscFunc cumulative = commonCumulativeMFDs.get(i);
						if (cumulative != null && (regionalMFDs == null || regionalMFDs.get(i) == null
								|| !sameCurve(regionalMFDs.get(i).getCumRateDistWithOffset(), cumulative)))
							commonCumulativeMFDs.set(i, null);
					}
					if (commonCumulativeMFDs.stream().allMatch(java.util.Objects::isNull))
						commonCumulativeMFDs = null;
				}
				return new RegionsOfInterest(regions, regionalMFDs, regionalTRTs, commonCumulativeMFDs);
			}
			
		};
	}

	@Override
	public RegionsOfInterest getForMergedRuptureSet(FaultSystemRupSet mergedRupSet, MergedRupSetMappings mappings,
			List<RegionsOfInterest> originalModules) {
		Preconditions.checkState(originalModules.size() == mappings.getNumInputRupSets());
		List<Region> mergedRegions = new ArrayList<>();
		List<IncrementalMagFreqDist> mergedRegionalMFDs = null;
		List<TectonicRegionType> mergedRegionalTRTs = null;
		List<UncertainArbDiscFunc> mergedCumulativeMFDs = new ArrayList<>();
		
		for (RegionsOfInterest roi : originalModules) {
			if (roi == null)
				continue;
			for (int r=0; r<roi.regions.size(); r++) {
				Region reg = roi.regions.get(r);
				TectonicRegionType trt = roi.regionalTRTs == null ? null : roi.regionalTRTs.get(r);
				IncrementalMagFreqDist mfd = roi.regionalMFDs == null ? null : roi.regionalMFDs.get(r);
				int prevIndex = mergedRegions.indexOf(reg);
				boolean add = prevIndex < 0;;
				if (prevIndex >= 0) {
					// duplicate region, but could be a different TRT
					TectonicRegionType prevTRT = mergedRegionalTRTs == null ? null : mergedRegionalTRTs.get(prevIndex);
					if (Objects.equal(trt, prevTRT)) {
						UncertainArbDiscFunc cumulative = roi.cumulativeMFDs == null ? null : roi.cumulativeMFDs.get(r);
						IncrementalMagFreqDist retained = mergedRegionalMFDs == null
								? null : mergedRegionalMFDs.get(prevIndex);
						if (mergedCumulativeMFDs.get(prevIndex) == null && cumulative != null && retained != null
								&& sameCurve(retained.getCumRateDistWithOffset(), cumulative))
							mergedCumulativeMFDs.set(prevIndex, cumulative);
						// skip if both null, or both non-null and equal
						continue;
					}
					// it's not identical, add it
					add = true;
				}
				if (add) {
					mergedRegions.add(reg);
					mergedCumulativeMFDs.add(roi.cumulativeMFDs == null ? null : roi.cumulativeMFDs.get(r));
					if (trt != null || mergedRegionalTRTs != null) {
						if (mergedRegionalTRTs == null)
							mergedRegionalTRTs = new ArrayList<>();
						while (mergedRegionalTRTs.size() < mergedRegions.size()-1)
							mergedRegionalTRTs.add(null);
						mergedRegionalTRTs.add(trt);
					}
					if (mfd != null || mergedRegionalMFDs != null) {
						if (mergedRegionalMFDs == null)
							mergedRegionalMFDs = new ArrayList<>();
						while (mergedRegionalMFDs.size() < mergedRegions.size()-1)
							mergedRegionalMFDs.add(null);
						mergedRegionalMFDs.add(mfd);
					}
				}
			}
		}
		if (mergedRegions.isEmpty())
			return null;
		return new RegionsOfInterest(mergedRegions, mergedRegionalMFDs, mergedRegionalTRTs,
				mergedCumulativeMFDs.stream().allMatch(java.util.Objects::isNull) ? null : mergedCumulativeMFDs);
	}

	@Override
	public Class<? extends RegionsOfInterest> getMergingType() {
		return RegionsOfInterest.class;
	}

}
