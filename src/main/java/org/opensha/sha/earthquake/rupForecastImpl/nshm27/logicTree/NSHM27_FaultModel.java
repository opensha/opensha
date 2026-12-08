package org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.opensha.commons.data.function.EvenlyDiscretizedFunc;
import org.opensha.commons.data.uncertainty.UncertainArbDiscFunc;
import org.opensha.commons.geo.Region;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemRupSet;
import org.opensha.sha.earthquake.faultSysSolution.RupSetFaultModel;
import org.opensha.sha.earthquake.faultSysSolution.RupSetSubsectioningModel;
import org.opensha.sha.earthquake.faultSysSolution.modules.ModelRegion;
import org.opensha.sha.earthquake.faultSysSolution.modules.RegionsOfInterest;
import org.opensha.sha.earthquake.faultSysSolution.modules.RupSetTectonicRegimes;
import org.opensha.sha.earthquake.faultSysSolution.util.FaultSysTools;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_ObservedMFDs;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_RegionLoader;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_RegionLoader.NSHM27_MapRegions;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_RegionLoader.NSHM27_SeismicityRegions;
import org.opensha.sha.magdist.IncrementalMagFreqDist;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Preconditions;

public interface NSHM27_FaultModel extends RupSetFaultModel, RupSetSubsectioningModel, LogicTreeNode.FixedWeightNode {
	
	public NSHM27_SeismicityRegions getSeismicityRegion();
	
	public TectonicRegionType getTectonicRegime();
	
	@Override
	public default void attachDefaultModules(FaultSystemRupSet rupSet) {
		NSHM27_SeismicityRegions seisReg = getSeismicityRegion();
		rupSet.addAvailableModule(() -> {
			return buildROI(seisReg);
		}, RegionsOfInterest.class);
		rupSet.addAvailableModule(() -> {
			return new ModelRegion(seisReg.load());
		}, ModelRegion.class);
		rupSet.addAvailableModule(() -> {
			return RupSetTectonicRegimes.constant(rupSet, getTectonicRegime());
		}, RupSetTectonicRegimes.class);
	}
	
	public static RegionsOfInterest buildROI(NSHM27_SeismicityRegions seisReg) throws IOException {
		TectonicRegionType[] trts = NSHM27_RegionLoader.getTRTs(seisReg);
		int size = (trts.length+1)*2;
		List<Region> trtRegions = new ArrayList<>(size);
		List<IncrementalMagFreqDist> trtMFDs = new ArrayList<>(size);
		List<TectonicRegionType> regionTRTs = new ArrayList<>(size);
		List<UncertainArbDiscFunc> cumulativeMFDs = new ArrayList<>(size);
		ROIObservations observations = ROIObservations.load(seisReg);
		Region fullReg = seisReg.load();
		Region mapRegion = NSHM27_MapRegions.valueOf(seisReg.name()).load();
		for (Region roi : List.of(fullReg, mapRegion)) {
			List<NSHM27_ObservedMFDs.Summary> summaries = roi == fullReg ? observations.full : observations.map;
			for (int i = 0; i < summaries.size(); i++) {
				TectonicRegionType trt = i == 0 ? null : trts[i - 1];
				NSHM27_ObservedMFDs.Summary summary = summaries.get(i);
				trtRegions.add(trt == null ? roi : cloneForTRT(roi, trt));
				trtMFDs.add(summary.incremental().deepClone());
				cumulativeMFDs.add(summary.cumulative().deepClone());
				regionTRTs.add(trt);
			}
		}
		return new RegionsOfInterest(trtRegions, trtMFDs, regionTRTs, cumulativeMFDs);
	}

	// The observed reference is identical across rupture sets and branches for a region.
	final class ROIObservations {
		private static final Map<NSHM27_SeismicityRegions, ROIObservations> CACHE =
				new EnumMap<>(NSHM27_SeismicityRegions.class);
		private final List<NSHM27_ObservedMFDs.Summary> full;
		private final List<NSHM27_ObservedMFDs.Summary> map;

		private ROIObservations(NSHM27_SeismicityRegions region) throws IOException {
			EvenlyDiscretizedFunc refMFD = FaultSysTools.initEmptyMFD(5.01, 9.01);
			NSHM27_ObservedMFDs observed = new NSHM27_ObservedMFDs(region, refMFD, NSHM27_SeisRateModelBranch::getPlotMmax);
			Map<TectonicRegionType, Double> fractions = observed.mapFractions(NSHM27_MapRegions.valueOf(region.name()).load());
			full = new ArrayList<>();
			map = new ArrayList<>();
			full.add(observed.summarizeTotal(null, NSHM27_ObservedMFDs.DEFAULT_TOTAL_SAMPLES));
			map.add(observed.summarizeTotal(fractions, NSHM27_ObservedMFDs.DEFAULT_TOTAL_SAMPLES));
			for (TectonicRegionType trt : NSHM27_RegionLoader.getTRTs(region)) {
				full.add(observed.summarizeTRT(trt));
				map.add(observed.summarizeTRT(trt, fractions.get(trt)));
			}
		}

		private static synchronized ROIObservations load(NSHM27_SeismicityRegions region) throws IOException {
			ROIObservations observations = CACHE.get(region);
			if (observations == null) {
				observations = new ROIObservations(region);
				CACHE.put(region, observations);
			}
			return observations;
		}
	}
	
	private static Region cloneForTRT(Region reg, TectonicRegionType trt) {
		reg = reg.clone();
		reg.setName(reg.getName()+" ("+NSHM27_RegionLoader.getNameForTRT(trt)+")");
		return reg;
	}

}
