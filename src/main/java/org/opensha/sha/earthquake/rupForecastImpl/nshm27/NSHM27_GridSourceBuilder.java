package org.opensha.sha.earthquake.rupForecastImpl.nshm27;

import java.awt.Color;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringTokenizer;
import java.util.function.Function;

import org.apache.commons.math3.stat.StatUtils;
import org.apache.commons.numbers.core.Precision;
import org.opensha.commons.calc.magScalingRelations.MagAreaRelationship;
import org.opensha.commons.calc.magScalingRelations.magScalingRelImpl.WC1994_MagLengthRelationship;
import org.opensha.commons.data.CSVFile;
import org.opensha.commons.data.WeightedList;
import org.opensha.commons.data.WeightedValue;
import org.opensha.commons.data.function.EvenlyDiscretizedFunc;
import org.opensha.commons.data.function.HistogramFunction;
import org.opensha.commons.data.xyz.GriddedGeoDataSet;
import org.opensha.commons.data.xyzw.GriddedGeoDepthValueDataSet;
import org.opensha.commons.data.xyzw.GriddedGeoDepthValueDataSet.DepthRediscretizationMethod;
import org.opensha.commons.geo.CubedGriddedRegion;
import org.opensha.commons.geo.GriddedRegion;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationUtils;
import org.opensha.commons.geo.Region;
import org.opensha.commons.gui.plot.GeographicMapMaker;
import org.opensha.commons.logicTree.LogicTreeBranch;
import org.opensha.commons.logicTree.LogicTreeLevel;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.commons.mapping.gmt.elements.GMT_CPT_Files;
import org.opensha.commons.util.ExceptionUtils;
import org.opensha.commons.util.cpt.CPT;
import org.opensha.commons.util.modules.ModuleArchive;
import org.opensha.sha.earthquake.FocalMechanism;
import org.opensha.sha.earthquake.PointSource;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemRupSet;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemSolution;
import org.opensha.sha.earthquake.faultSysSolution.modules.FaultCubeAssociations;
import org.opensha.sha.earthquake.faultSysSolution.modules.FaultGridAssociations;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceList;
import org.opensha.sha.earthquake.faultSysSolution.modules.ModelRegion;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceList.FiniteRuptureConverter;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceList.GriddedRupture;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceList.GriddedRuptureProperties;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceList.GriddedRupturePropertiesBuilder;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceList.GriddedRupturePropertiesCache;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceProvider;
import org.opensha.sha.earthquake.faultSysSolution.modules.MFDGridSourceProvider;
import org.opensha.sha.earthquake.faultSysSolution.util.FaultSysTools;
import org.opensha.sha.earthquake.faultSysSolution.util.MaxMagOffFaultBranchNode;
import org.opensha.sha.earthquake.nshmp.seismicity.CrustalGridSourceBuilder;
import org.opensha.sha.earthquake.nshmp.seismicity.CrustalGridSourceBuilder.NearFaultCarveOutModel;
import org.opensha.sha.earthquake.nshmp.seismicity.CrustalGridSourceBuilder.NucleationPDF_3D;
import org.opensha.sha.earthquake.nshmp.seismicity.CrustalGridSourceBuilder.RuptureBuilder;
import org.opensha.sha.earthquake.nshmp.seismicity.CrustalGridSourceBuilder.RuptureRateBalancingModel;
import org.opensha.sha.earthquake.rupForecastImpl.nshm23.gridded.NSHM23_AbstractGridSourceProvider;
import org.opensha.sha.earthquake.rupForecastImpl.nshm23.gridded.NSHM23_FaultCubeAssociations;
import org.opensha.sha.earthquake.rupForecastImpl.nshm23.gridded.NSHM23_SingleRegionGridSourceProvider;
import org.opensha.sha.earthquake.rupForecastImpl.nshm23.gridded.NSHM23_SingleRegionGridSourceProvider.NSHM23_WUS_FiniteRuptureConverter;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_CrustalFaultModels;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_DeclusteringAlgorithms;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_FaultModel;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_InterfaceFaultModels;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_InterfaceMinSubSects;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_InterfaceMFDModel;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_InterfaceSeismicityMomentReduction;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_LogicTree;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_SeisRateModel;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_SeisSmoothingAlgorithms;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.NSHM27_VolcanicSeisRateModel;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.InterfaceGridAssociations;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_SeisPDF_Loader;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_RegionLoader.NSHM27_SeismicityRegions;
import org.opensha.sha.earthquake.rupForecastImpl.prvi25.logicTree.PRVI25_SubductionScalingRelationships;
import org.opensha.sha.earthquake.util.GriddedSeismicitySettings;
import org.opensha.sha.magdist.IncrementalMagFreqDist;
import org.opensha.sha.util.FocalMech;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Preconditions;
import com.google.common.io.Files;
import com.google.common.primitives.Doubles;

import scratch.UCERF3.erf.ETAS.SeisDepthDistribution;

public class NSHM27_GridSourceBuilder {
	
	// for intraslab sources, assign these IDs as associated sections (even though there aren't sections with these IDs)
	// so that we can track them later and in nshmp-haz
	public static final int GNMI_SLAB_ASSOC_ID = 9300;
	public static final int AMSAM_SLAB_ASSOC_ID = 9800;
	
	// for volcanic sources, assign these IDs as associated sections (even though there aren't sections with these IDs)
	// so that we can track them later and in nshmp-haz
	public static final int AMSAM_VOLCANIC_ASSOC_ID = 9900;
	
	public static final double OVERALL_MMIN = 2.55;

	private static EnumMap<NSHM27_SeismicityRegions, GriddedGeoDataSet> interfaceGridDepths;
	private static EnumMap<NSHM27_SeismicityRegions, GriddedGeoDataSet> interfaceGridStrikes;
	private static EnumMap<NSHM27_SeismicityRegions, GriddedGeoDataSet> interfaceGridDips;
	
	public static final double INTERFACE_MAX_HYOPCENTRAL_DEPTH = 60d;
	public static final double INTERFACE_MAX_GRID_FINITE_DEPTH = Double.POSITIVE_INFINITY;
	
//	public static double[] SLAB_DEPTH_REDISCRETIZATION = { 10, 20, 30, 40, 60, 80, 100, 150, 200, 250, 350, 450, 550 };
	public static double[] SLAB_DEPTH_REDISCRETIZATION = { 10, 20, 40, 60, 100, 150, 250, 350, 450, 550 };
	
	/**
	 * If true, slab ruptures are given finite lengths (using the 'geomat' formulat from nshmp-lib) and DDWs. They will
	 * be centered at the grid node, except taking care to ensure they don't extend above bathymetric depths if
	 * ADJUST_CRUSTAL_DEPTHS_TO_BATHYMETRY is also true.
	 */
	public static final boolean SLAB_FININTE_GEOMETRY = true;
	
	public static final double MIN_RATE_THRESHOLD = 1e-10; // approximately 1 in the age of the known universe
	
	public static boolean RATE_BALANCE_CRUSTAL_GRIDDED = true;
	
	/*
	 * These are calculated from the focal mechanisms available in the gamma model catalogs and classified as P_Crustal>0.
	 * Counts are weighted by their P_Crustal, and use the nearest mechanism. See NSHM27_CatalogEventClassifier for details
	 * or to re-calculate based on updated catalogs.
	 */
	public static final WeightedList<FocalMech> CRUSTAL_MECHS_AMSAM = WeightedList.of(
			new WeightedValue<>(FocalMech.STRIKE_SLIP, 0.80),
			new WeightedValue<>(FocalMech.REVERSE, 0.10),
			new WeightedValue<>(FocalMech.NORMAL, 0.10));
	public static final WeightedList<FocalMech> CRUSTAL_MECHS_GNMI = WeightedList.of(
			new WeightedValue<>(FocalMech.STRIKE_SLIP, 0.12),
			new WeightedValue<>(FocalMech.REVERSE, 0.10),
			new WeightedValue<>(FocalMech.NORMAL, 0.78));
	
	/*
	 * These values come from 2 sources. First, 4 of the 1995 Vailulu'u swarm events were identified as vertical-P
	 * compensated-linear-vector-dipole (CLVD) earthquakes by Shuler et al. (2013; https://doi.org/10.1029/2012JB009721;
	 * see section 4.4 and Figure 9). Their companion paper (Shuler et al., 2013; https://doi.org/10.1002/jgrb.50131)
	 * interpreted such events as dip-slip motion on curved normal faults, although they did not focus specifically on
	 * the 1995 Vailulu'u events.
	 * 
	 * Second, Lin & Okubo (2016; https://doi.org/10.1002/2016JB013042) prepared a high quality focal mechanism catalog
	 * for Hawaii, primarily consisting of small earthquakes. Their Table 3 lists the following proportions of
	 * seismicity for the 2 caldera zones:
	 * 
	 * Kīlauea caldera:		37/32/31 (SS/R/N)
	 * Mauna Loa caldera:	38/42/20 (SS/R/N)
	 * Approx Average:		37.5/37/25.5 (SS/R/N)
	 * 
	 * So the Hawaii analog is approximately equal reverse and SS, and little less normal. The 1995 Samoa (Vailulu'u)
	 * vertical-P CLVD observation is interpreted as normal, and that sequence is the basis of the rate model. Giving
	 * 50/50 weight to each yields 18.75/18.5/62.75, which we round to 20/20/60.
	 */
	public static final WeightedList<FocalMech> VOLCANIC_MECHS_AMSAM = WeightedList.of(
			new WeightedValue<>(FocalMech.STRIKE_SLIP, 0.20),
			new WeightedValue<>(FocalMech.REVERSE, 0.20),
			new WeightedValue<>(FocalMech.NORMAL, 0.60));
	
	public static boolean ADJUST_CRUSTAL_DEPTHS_TO_BATHYMETRY = true;
	
	public static void doPreGridBuildHook(FaultSystemSolution sol, LogicTreeBranch<?> faultBranch) throws IOException {
		doPreGridBuildHook(sol == null ? null : sol.getRupSet(), faultBranch);
	}
	
	public static void doPreGridBuildHook(FaultSystemRupSet rupSet, LogicTreeBranch<?> faultBranch) throws IOException {
		if (!offerAssociations(rupSet, faultBranch)) {
			// this means it was already there (nothing added this time), double check compatibility
			
			NSHM27_FaultModel fm = faultBranch.getValue(NSHM27_FaultModel.class);
			if (fm == null)
				// probably a slab branch, skip
				return;
			NSHM27_SeismicityRegions seisReg = fm.getSeismicityRegion();
			GriddedRegion modelGrid = initGridReg(seisReg);
			
			FaultGridAssociations assoc = rupSet.requireModule(FaultGridAssociations.class);
			Preconditions.checkState(assoc.getRegion().equals(modelGrid));
		}
	}
	
	public static boolean offerAssociations(FaultSystemRupSet rupSet, LogicTreeBranch<?> faultBranch) {
		NSHM27_FaultModel fm = faultBranch.getValue(NSHM27_FaultModel.class);
		if (fm == null)
			// nothing added
			return false;
		NSHM27_SeismicityRegions seisReg = fm.getSeismicityRegion();
		if (fm instanceof NSHM27_CrustalFaultModels) {
			return rupSet.offerAvailableModule(() -> {
				GriddedRegion modelGrid = initGridReg(seisReg);
				return new NSHM23_FaultCubeAssociations(rupSet, new CubedGriddedRegion(modelGrid),
						NSHM23_SingleRegionGridSourceProvider.DEFAULT_MAX_FAULT_NUCL_DIST);
			}, FaultCubeAssociations.class);
		} else if (fm instanceof NSHM27_InterfaceFaultModels) {
			return rupSet.offerAvailableModule(() -> {
				GriddedRegion modelGrid = initGridReg(seisReg);
				return new InterfaceGridAssociations(rupSet.getFaultSectionDataList(), modelGrid);
			}, FaultGridAssociations.class);
		}
		throw new IllegalStateException("Unexpected fm: "+fm);
	}
	
	public static double[] getInterfaceSectMinMag(FaultSystemRupSet rupSet, LogicTreeBranch<?> branch) {
		int numSects = rupSet.getNumSections();
		double[] ret = new double[numSects];
		int minNumSects = 1;
		if (branch.hasValue(NSHM27_InterfaceMinSubSects.class))
			minNumSects = branch.requireValue(NSHM27_InterfaceMinSubSects.class).getValue();
		for (int s=0; s<numSects; s++) {
			if (minNumSects == 1) {
				ret[s] = rupSet.getMinMagForSection(s);
			} else {
				ret[s] = Double.POSITIVE_INFINITY;;
				for (int r : rupSet.getRupturesForSection(s)) {
					if (rupSet.getSectionsIndicesForRup(r).size() >= minNumSects) {
						ret[s] = Math.min(ret[s], rupSet.getMagForRup(r));
					}
				}
			}
		}
		return ret;
	}
	
	public static GriddedRegion initGridReg(NSHM27_SeismicityRegions seisReg) {
		try {
			return new GriddedRegion(seisReg.load(), 0.1, GriddedRegion.ANCHOR_0_0);
		} catch (IOException e) {
			throw ExceptionUtils.asRuntimeException(e);
		}
	}
	
	public static GriddedGeoDataSet loadBathymetry(NSHM27_SeismicityRegions seisReg) throws IOException {
		GriddedRegion gridReg = initGridReg(seisReg);
		
		String mapPath = seisReg.getResourcePath();
		Preconditions.checkState(mapPath.endsWith(".geojson"));
		String depthPath = mapPath.substring(0, mapPath.lastIndexOf(".geojson"))+"-depths.xyz";
		InputStream depthIS = NSHM27_SeismicityRegions.class.getResourceAsStream(depthPath);
		Preconditions.checkNotNull(depthIS, "Bathymetry data could not be located: %s", depthPath);
		BufferedReader bRead = new BufferedReader(new InputStreamReader(depthIS));
		String line = null;
		int index = 0;
		GriddedGeoDataSet ret = new GriddedGeoDataSet(gridReg);
		// init all to NaN
		ret.scale(Double.NaN);
		while ((line = bRead.readLine()) != null) {
			line = line.trim();
			if (line.isBlank() || line.startsWith("#"))
				continue;
			StringTokenizer tok = new StringTokenizer(line);
			Preconditions.checkState(tok.countTokens() == 3);
			double lon = Double.parseDouble(tok.nextToken());
			double lat = Double.parseDouble(tok.nextToken());
			double depth = Double.parseDouble(tok.nextToken());
			Location loc = new Location(lat, lon);
			Preconditions.checkState(gridReg.indexForLocation(loc) == index);
			
			ret.set(index, depth);
			
			index++;
		}
		Preconditions.checkState(index == ret.size());
		bRead.close();
		return ret;
	}
	
	public static GriddedGeoDataSet loadInterfaceDepths(NSHM27_SeismicityRegions seisReg) throws IOException {
		loadInterfaceDepthStrikeData(seisReg);
		return interfaceGridDepths.get(seisReg).copy();
	}
	
	public static GriddedGeoDataSet loadInterfaceStrikes(NSHM27_SeismicityRegions seisReg) throws IOException {
		loadInterfaceDepthStrikeData(seisReg);
		return interfaceGridStrikes.get(seisReg).copy();
	}
	
	public static GriddedGeoDataSet loadInterfaceDips(NSHM27_SeismicityRegions seisReg) throws IOException {
		loadInterfaceDepthStrikeData(seisReg);
		return interfaceGridDips.get(seisReg).copy();
	}
	
	private synchronized static void loadInterfaceDepthStrikeData(NSHM27_SeismicityRegions seisReg) throws IOException {
		if (interfaceGridDepths == null) {
			interfaceGridDepths = new EnumMap<>(NSHM27_SeismicityRegions.class);
			interfaceGridStrikes = new EnumMap<>(NSHM27_SeismicityRegions.class);
			interfaceGridDips = new EnumMap<>(NSHM27_SeismicityRegions.class);
		}
		
		if (!interfaceGridDepths.containsKey(seisReg)) {
			String prefix = switch (seisReg) {
			case AMSAM: {
				yield "ker_slab2_";
			}
			case GNMI: {
				yield "izu_slab2_";
			}
			default:
				throw new IllegalArgumentException("Unexpected value: " + seisReg);
			};
			String suffix = "_02.24.18.xyz";
			GriddedGeoDataSet[] xyzs = new GriddedGeoDataSet[3];
			String[] names = {
					prefix+"dep"+suffix,
					prefix+"str"+suffix,
					prefix+"dip"+suffix
			};
			
			GriddedRegion gridReg = initGridReg(seisReg);
			
			File dir = new File(NSHM27_InvConfigFactory.locateDataDirectory(), "slab2");
			
			for (int i=0; i<xyzs.length; i++) {
				GriddedGeoDataSet xyz = new GriddedGeoDataSet(gridReg);
				// initialize to NaN
				xyz.scale(Double.NaN);
				File file = new File(dir, names[i]);
				Preconditions.checkState(file.exists(), "File doesn't exist: %s", file.getAbsolutePath());
				
				CSVFile<Double> csv = CSVFile.readFileNumeric(file, true, 0);
				int numSkipped = 0;
				for (int row=0; row<csv.getNumRows(); row++) {
					double lon = csv.get(row, 0);
					if (lon < 0)
						lon += 360d;
					double lat = csv.get(row, 1);
					double val = csv.get(row, 2);
					if (Double.isNaN(val)) {
						numSkipped++;
						continue;
					}
					Location loc = new Location(lat, lon);
					int index = gridReg.indexForLocation(loc);
					if (index < 0) {
						numSkipped++;
						continue;
					}
					if (LocationUtils.areSimilar(loc, xyz.getLocation(index)))
						// perfect match, always keep
						xyz.set(index, val);
					else if (!Double.isNaN(val))
						// offset grid, only fill in if not matched previously
						xyz.set(index, val);
					else
						numSkipped++;
				}
				xyzs[i] = xyz;
				
				int numFilled = 0;
				for (int j=0; j<xyz.size(); j++)
					if (!Double.isNaN(xyz.get(j)))
						numFilled++;
				
				System.out.println("\tFilled in data for "+numFilled+"/"+xyz.size()+" Slab2 grid nodes (skipped "+numSkipped+" from file)");
			}
			
			interfaceGridDips.put(seisReg, xyzs[2]);
			interfaceGridStrikes.put(seisReg, xyzs[1]);
			// the Slab2 files give elevation
			xyzs[0].scale(-1);
			interfaceGridDepths.put(seisReg, xyzs[0]);
		}
	}
	
	private static void plotInterfaceDepthStrikeData(NSHM27_SeismicityRegions seisReg, File outputDir) throws IOException {
		GeographicMapMaker mapMaker = new GeographicMapMaker(seisReg.load());
		mapMaker.setFaultSections(NSHM27_InterfaceFaultModels.regionDefault(seisReg).getFaultSections());
		
		loadInterfaceDepthStrikeData(seisReg);
		
		Color trans = new Color(255, 255, 255, 0);
		
		CPT depthCPT = GMT_CPT_Files.SEQUENTIAL_LAJOLLA_UNIFORM.instance().reverse().rescale(0d, 100d);
		depthCPT.setNanColor(trans);
		
		CPT dipCPT = GMT_CPT_Files.SEQUENTIAL_LAJOLLA_UNIFORM.instance().reverse().rescale(0d, 90d);
		dipCPT.setNanColor(trans);
		
		CPT strikeCPT = GMT_CPT_Files.RAINBOW_UNIFORM.instance().reverse().rescale(0d, 360d);
		strikeCPT.setNanColor(trans);
		
		String prefix = seisReg.name()+"_interface_slab2";
		
		mapMaker.plotXYZData(loadInterfaceDepths(seisReg), depthCPT, "Interface Slab2 depth (km)");
		mapMaker.plot(outputDir, prefix+"_depths", " ");
		
		mapMaker.plotXYZData(loadInterfaceDips(seisReg), dipCPT, "Interface Slab2 dip (degrees)");
		mapMaker.plot(outputDir, prefix+"_dips", " ");
		
		mapMaker.plotXYZData(loadInterfaceStrikes(seisReg), strikeCPT, "Interface Slab2 strike (degrees)");
		mapMaker.plot(outputDir, prefix+"_strikes", " ");
	}
	
	private static boolean isInterfaceRateToFullMmax(LogicTreeBranch<?> fullBranch) {
		// make the gridded seismicity model always match the full observed rate within it's magnitude range (always overcounts total rate)
		//				boolean rateToFullMmax = false;

		// same as above, except when on the extrapolate branch, the true rate will be preserved across both
		//				boolean rateToFullMmax = NSHM27_InterfaceMFDModel.isExtrapolated(fullBranch);

		// do for all branches except for the no-adjustment branch
		// will only under-count total rate if the DM is below extrapolation from observed seismicity, which is rarely the case
		// for these regions (only extreme lower tail DM samples would do this). On all other branches (unless
		// the extrapolated MFD model is chosen), there will still be a net overcount relative to observed seismicity but it will be
		// slightly smaller than if rateToFullMmax was false
		NSHM27_InterfaceSeismicityMomentReduction reduction =
				fullBranch.getValue(NSHM27_InterfaceSeismicityMomentReduction.class);
		return NSHM27_InterfaceMFDModel.isExtrapolated(fullBranch)
				|| reduction != null && reduction != NSHM27_InterfaceSeismicityMomentReduction.NONE;
	}
	
	public static IncrementalMagFreqDist buildInterfaceGriddedMFD(NSHM27_SeismicityRegions seisRegion, LogicTreeBranch<?> fullBranch,
			EvenlyDiscretizedFunc refMFD, double gridMmax, double faultMmax) {
		// this function will build target MFDs that match the rate model up to a given gridded Mmax; the question is whether to:
		// 1. scale total rate to gridded Mmax, i.e., the gridded model will match the observed rate
		// 2. scale total rate to full on-fault Mmax, such that the whole model would match the observed rate if the
		// interface DM happened to perfectly match the obs rate model (or if explicitly set to extrapolate from it)

		boolean rateToFullMmax = isInterfaceRateToFullMmax(fullBranch);
		
		NSHM27_SeisRateModel rateBranch = fullBranch.requireValue(NSHM27_SeisRateModel.class);
		
		if (rateToFullMmax) {
			double snappedFullMMax = refMFD.getX(refMFD.getClosestXIndex(faultMmax));
			IncrementalMagFreqDist mfd = rateBranch.build(seisRegion, TectonicRegionType.SUBDUCTION_INTERFACE,
					fullBranch, refMFD, snappedFullMMax);
			// now zero out above mMax
			for (int i=mfd.getClosestXIndex(gridMmax)+1; i<mfd.size(); i++)
				mfd.set(i, 0d);
			return mfd;
		}
		
		return rateBranch.build(seisRegion, TectonicRegionType.SUBDUCTION_INTERFACE, fullBranch, refMFD, gridMmax);
	}
	
	public static GridSourceList buildInterfaceGridSourceList(FaultSystemSolution sol, LogicTreeBranch<?> fullBranch,
			NSHM27_SeismicityRegions seisRegion) throws IOException {
		return buildInterfaceGridSourceList(sol.getRupSet(), fullBranch, seisRegion);
	}
	
	public static GridSourceList buildInterfaceGridSourceList(FaultSystemRupSet rupSet, LogicTreeBranch<?> fullBranch,
			NSHM27_SeismicityRegions seisRegion) throws IOException {
		MagAreaRelationship scale = fullBranch.requireValue(PRVI25_SubductionScalingRelationships.class).getMagAreaRelationship();
		
//		final boolean D = false;
		
		System.out.println("Building interface GridSourceList for "+seisRegion);
		
		double[] sectMinMags = getInterfaceSectMinMag(rupSet, fullBranch);
		double avgMinMag = StatUtils.mean(sectMinMags);
		
		NSHM27_DeclusteringAlgorithms decluster = fullBranch.requireValue(NSHM27_DeclusteringAlgorithms.class);
		NSHM27_SeisSmoothingAlgorithms smooth = fullBranch.requireValue(NSHM27_SeisSmoothingAlgorithms.class);
		
		IncrementalMagFreqDist refMFD;
		double faultMmax;
		if (isInterfaceRateToFullMmax(fullBranch)) {
			// we need the MFD with total rate up to full Mmax, but then with rates removed above gridded Mmax
			faultMmax = NSHM27_InvConfigFactory.getIncludeRuptureMmax(rupSet, fullBranch);
			refMFD = FaultSysTools.initEmptyMFD(OVERALL_MMIN, faultMmax+0.1);
		} else {
			// we're only going to gridded Mmax, but include a small buffer
			faultMmax = Double.NaN;
			refMFD = FaultSysTools.initEmptyMFD(OVERALL_MMIN, StatUtils.max(sectMinMags)+0.1);
		}
		
		Map<Double, IncrementalMagFreqDist> mMaxMFDCache = new HashMap<>();
		
		GriddedGeoDataSet depths = loadInterfaceDepths(seisRegion);
		GriddedGeoDataSet dips = loadInterfaceDips(seisRegion);
		GriddedGeoDataSet strikes = loadInterfaceStrikes(seisRegion);
		double rake = 90d;
		
		GriddedGeoDataSet pdf = NSHM27_SeisPDF_Loader.load2D(seisRegion,
				TectonicRegionType.SUBDUCTION_INTERFACE, decluster, smooth);
		GriddedGeoDataSet clippedPDF = new GriddedGeoDataSet(pdf.getRegion());
		int skipped = 0;
		double skippedWt = 0d;
		double overallMinDepth = Double.POSITIVE_INFINITY;
		for (int i=0; i<pdf.size(); i++) {
			double val = pdf.get(i);
			double depth = depths.get(i);
			if (Double.isFinite(depth))
				overallMinDepth = Math.min(overallMinDepth, depth);
			if (val > 0) {
				if (!Double.isFinite(depth) || depth > INTERFACE_MAX_HYOPCENTRAL_DEPTH
						|| !Double.isFinite(dips.get(i)) || !Double.isFinite(strikes.get(i))) {
					skippedWt += val;
					skipped++;
					continue;
				}
				clippedPDF.set(i, val);
			}
		}
		if (skipped > 0) {
			System.err.println("WARNING: clipped out "+skipped+" interface PDF locations with skippedWt="+(float)skippedWt+" for "+fullBranch);
			clippedPDF.scale(1d/clippedPDF.getSumZ());
		}
		
		FaultGridAssociations assoc = rupSet.requireModule(FaultGridAssociations.class);
		Preconditions.checkState(assoc.getRegion().equals(clippedPDF.getRegion()));
		
		List<List<GriddedRupture>> ruptureLists = new ArrayList<>(clippedPDF.size());
		int rupCount = 0;
		for (int n=0; n<clippedPDF.size(); n++) {
			if (clippedPDF.get(n) == 0d) {
				ruptureLists.add(null);
				continue;
			}
//			FocalMechanism mech = new FocalMechanism(strikes.get(n), dips.get(n), 90d)
			double strike = strikes.get(n);
			double dip = dips.get(n);
			double dipRad = Math.toRadians(dip);
			double depth = depths.get(n);
			Location loc = clippedPDF.getLocation(n);
			
			Map<Integer, Double> sectFracts = assoc.getScaledSectFracsOnNode(n);
			
			int[] assocIDs = null;
			double[] assocFracts = null;
			double mMax;
			if (sectFracts == null || sectFracts.isEmpty()) {
				mMax = refMFD.getX(refMFD.getClosestXIndex(avgMinMag-0.1));
			} else {
				double avgSectMmin = 0d;
				double sumWeight = 0d;
				List<Integer> ids = new ArrayList<>(sectFracts.keySet());
				assocIDs = new int[ids.size()];
				assocFracts = new double[ids.size()];
				for (int i=0; i<ids.size(); i++) {
					int sectIndex = ids.get(i);
					assocIDs[i] = sectIndex;
					assocFracts[i] = sectFracts.get(sectIndex);
					avgSectMmin += sectMinMags[sectIndex]*assocFracts[i];
					sumWeight += assocFracts[i];
				}
				avgSectMmin /= sumWeight;
				mMax = refMFD.getX(refMFD.getClosestXIndex(avgSectMmin-0.1));
			}
			IncrementalMagFreqDist mfd = mMaxMFDCache.get(mMax);
			if (mfd == null) {
//				mfd = mfdBuilderFunc.apply(mMax);
				mfd = buildInterfaceGriddedMFD(seisRegion, fullBranch, refMFD, mMax, faultMmax);
//				System.out.println("MFD with mMax="+mMax+":\n"+mfd);
				mMaxMFDCache.put(mMax, mfd);
			}
			mfd = mfd.deepClone();
			mfd.scale(clippedPDF.get(n));
			
			List<GriddedRupture> ruptureList = new ArrayList<>(refMFD.getClosestXIndex(mMax)+1);
			ruptureLists.add(ruptureList);
			for (int i=0; i<mfd.size(); i++) {
				double mag = mfd.getX(i);
				double rate = mfd.getY(i);
				
				if (rate == 0d || (float)mag < (float)OVERALL_MMIN)
					continue;
				
				double area = scale.getMedianArea(mag);
				double sqRtArea = Math.sqrt(area);
				
				double hypocentralDAS = Double.NaN;
				double hypocentralDepth = depth;
				Preconditions.checkState(Double.isFinite(depth), "closestDepth=%s?", depth);
				
				// make a square
				double ddw = sqRtArea;
				double length = sqRtArea;
				// figure out upper/lower, making sure they don't exceed sectUpper or sectLower
				
				double vertDDW = ddw*Math.sin(dipRad);
				Preconditions.checkState(Double.isFinite(vertDDW),
						"vertDDW=%s with ddw=%s, dip=%s, dipRad=%s", vertDDW, ddw, dip, dipRad);
				double calcUpper = hypocentralDepth - 0.5*vertDDW;
				double upper, lower;
				if (calcUpper < overallMinDepth) {
					// snap upper edge
					upper = overallMinDepth;
					lower = upper + vertDDW;
				} else {
					// uncomment if we want t a depth lower limit
					double calcLower = hypocentralDepth + 0.5*vertDDW;
					if (calcLower > INTERFACE_MAX_GRID_FINITE_DEPTH) {
						// snap to lower edge
						lower = INTERFACE_MAX_GRID_FINITE_DEPTH;
						upper = INTERFACE_MAX_GRID_FINITE_DEPTH - vertDDW;
					} else {
						// no issue
						upper = calcUpper;
						lower = calcLower;
					}
				}
				
//				if (DD) {
//					System.out.println("\tM"+(float)mag+" with depth="+(float)hypocentralDepth+", range=["+(float)upper+", "+(float)lower+"]");
//				}

				Preconditions.checkState(Double.isFinite(upper));
				Preconditions.checkState(Double.isFinite(lower), "lower=%s? depthLowerLimit=%s, ddw=%s", lower, INTERFACE_MAX_GRID_FINITE_DEPTH, ddw);
				GriddedRuptureProperties props = new GriddedRuptureProperties(
						mag, rake, dip, strike, null,
						upper, lower, length, hypocentralDepth, hypocentralDAS,
						TectonicRegionType.SUBDUCTION_INTERFACE);
				ruptureList.add(new GriddedRupture(n, loc, props, rate, assocIDs, assocFracts));
				rupCount++;
			}
		}
		
		System.out.println("Built "+rupCount+" ruptures");
		
		return new GridSourceList.Precomputed(pdf.getRegion(), TectonicRegionType.SUBDUCTION_INTERFACE, ruptureLists);
	}
	
	public static GridSourceList buildIntraslabGridSourceList(LogicTreeBranch<?> fullBranch, NSHM27_SeismicityRegions seisRegion) throws IOException {
		NSHM27_SeisRateModel rateBranch = fullBranch.requireValue(NSHM27_SeisRateModel.class);
		NSHM27_DeclusteringAlgorithms decluster = fullBranch.requireValue(NSHM27_DeclusteringAlgorithms.class);
		NSHM27_SeisSmoothingAlgorithms smooth = fullBranch.requireValue(NSHM27_SeisSmoothingAlgorithms.class);
		
		double mMax = fullBranch.requireValue(MaxMagOffFaultBranchNode.class).getMaxMagOffFault();
		
		IncrementalMagFreqDist refMFD = FaultSysTools.initEmptyMFD(OVERALL_MMIN, mMax+0.1);
		
		IncrementalMagFreqDist totalGR = rateBranch.build(seisRegion, TectonicRegionType.SUBDUCTION_SLAB,
				fullBranch, refMFD, refMFD.getX(refMFD.getClosestXIndex(mMax-0.001)));
		GriddedGeoDepthValueDataSet pdf = NSHM27_SeisPDF_Loader.load3D(
				seisRegion, TectonicRegionType.SUBDUCTION_SLAB, decluster, smooth);
		return buildIntraslabGridSourceList(seisRegion, totalGR, pdf, SLAB_DEPTH_REDISCRETIZATION);
	}

	/**
	 * Builds intraslab sources from a regional MFD and a normalized 3D PDF. A null depth array keeps
	 * the PDF's input depths. The standard rate threshold is applied after any depth rediscretization.
	 */
	public static GridSourceList buildIntraslabGridSourceList(NSHM27_SeismicityRegions seisRegion,
			IncrementalMagFreqDist totalGR, GriddedGeoDepthValueDataSet pdf, double[] rediscretizedDepths)
			throws IOException {
		double m5Rate = totalGR.getCumRate(totalGR.getClosestXIndex(5.05));
		
		// this is what nshm23 did for NSHM23 Cascadia and PRVI25
		// slab GMMs don't even use these according to Peter
		double rake = 0d;
		double dip = 90d;
		double strike = Double.NaN;
		
		Preconditions.checkState((float)pdf.getSumValues() == 1f);
		if (rediscretizedDepths != null) {
			StringBuilder depthStr = null;
			for (double depth : rediscretizedDepths) {
				if (depthStr == null)
					depthStr = new StringBuilder();
				else
					depthStr.append(",");
				depthStr.append((float)depth);
			}
			System.out.println("rediscretizing to depths: "+depthStr);
			int origNum = pdf.size();
			pdf = pdf.rediscretizeDepths(rediscretizedDepths, DepthRediscretizationMethod.PRESERVE_SUM);
			System.out.println("Reduced from "+origNum+" to "+pdf.size()+" locations");
			double rediscrSum = pdf.getSumValues();
			Preconditions.checkState((float)rediscrSum == 1f, "Bad PDF sum=%s", rediscrSum);
		} else if (MIN_RATE_THRESHOLD > 0d) {
			pdf = pdf.copy();
		}
		if (MIN_RATE_THRESHOLD > 0) {
			double fractFilteredOut = 0d;
			int numFilteredOut = 0;
			int size = pdf.size();
			for (int i=0; i<size; i++) {
				double fract = pdf.get(i);
				if (fract > 0d) {
					double rate = fract*m5Rate;
					if (rate < MIN_RATE_THRESHOLD) {
						pdf.set(i, 0d);
						numFilteredOut++;
						fractFilteredOut += fract;
					}
				}
			}
			if (numFilteredOut > 0) {
				System.out.println("Filtered out "+numFilteredOut+"/"+size+" slab locations (fract="
						+fractFilteredOut+") with rates < "+MIN_RATE_THRESHOLD);
				pdf.scale(1d/pdf.getSumValues());
			}
		}
		Preconditions.checkState((float)pdf.getSumValues() == 1f);
		
		GriddedRegion gridReg = pdf.getRegion();
		
		List<List<GriddedRupture>> ruptureLists = new ArrayList<>(gridReg.getNodeCount());
		
		int assocID = switch (seisRegion) {
		case AMSAM:
			yield AMSAM_SLAB_ASSOC_ID;
		case GNMI:
			yield GNMI_SLAB_ASSOC_ID;
		default:
			throw new IllegalArgumentException("Unexpected value: " + seisRegion);
		};
		final int[] assocIDarray = {assocID};
		final double[] assocFractArray = {1d};
		
		GriddedGeoDataSet bathymetry = SLAB_FININTE_GEOMETRY && ADJUST_CRUSTAL_DEPTHS_TO_BATHYMETRY ? loadBathymetry(seisRegion) : null;
		
		int rupCount = 0;
		GriddedRupturePropertiesCache propsCache = new GriddedRupturePropertiesCache();
		for (int gridIndex=0; gridIndex<gridReg.getNodeCount(); gridIndex++) {
			List<GriddedRupture> ruptureList = new ArrayList<>();
			ruptureLists.add(ruptureList);
			
			Location gridLoc = gridReg.getLocation(gridIndex);
			
			double minDepth = 0;
			if (bathymetry != null) {
				Preconditions.checkState(bathymetry.indexOf(gridLoc) == gridIndex);
				minDepth = Double.max(0d, Precision.round(bathymetry.get(gridIndex), 0));
			}
			
			for (int d=0; d<pdf.getDepthCount(); d++) {
				double fract = pdf.get(gridIndex, d);
				if (fract > 0d) {
					double depth = pdf.getDepth(d);
					for (int i=0; i<totalGR.size(); i++) {
						double mag = totalGR.getX(i);
						double rate = totalGR.getY(i)*fract;
						
						if (rate == 0d || (float)mag < (float)OVERALL_MMIN)
							continue;
						
						double upper, lower, length;
						if (SLAB_FININTE_GEOMETRY) {
							length = NSHM23_WUS_FiniteRuptureConverter.getSlabLength(mag);
							// square until it hits max width of 8km
							double width = Math.min(NSHM23_WUS_FiniteRuptureConverter.NSHM23_SLAB_WIDTH, length);
							// centered on specified depth, unless that pushes us above seafloor
							Preconditions.checkState(dip == 90d);
							upper = Math.max(minDepth, depth - 0.5*width);
							lower = upper + width;
						} else {
							// true point source
							upper = depth;
							lower = depth;
							length = 0d;
						}
						
						GriddedRuptureProperties props = propsCache.getCached(new GriddedRuptureProperties(mag, rake, dip, strike, null,
								upper, lower, length, Double.NaN, Double.NaN, TectonicRegionType.SUBDUCTION_SLAB));
						ruptureList.add(new GriddedRupture(gridIndex, gridLoc, props, rate, assocIDarray, assocFractArray));
						rupCount++;
					}
				}
			}
		}
		
		System.out.println("Built "+rupCount+" ruptures");
		
		return new GridSourceList.Precomputed(gridReg, TectonicRegionType.SUBDUCTION_SLAB, ruptureLists);
	}
	
	public static GridSourceList buildCrustalGridSourceProv(FaultSystemSolution sol, LogicTreeBranch<?> fullBranch,
			NSHM27_SeismicityRegions seisRegion) throws IOException {
		NSHM27_SeisRateModel rateBranch = fullBranch.requireValue(NSHM27_SeisRateModel.class);
		NSHM27_DeclusteringAlgorithms decluster = fullBranch.requireValue(NSHM27_DeclusteringAlgorithms.class);
		NSHM27_SeisSmoothingAlgorithms smooth = fullBranch.requireValue(NSHM27_SeisSmoothingAlgorithms.class);
		
		double mMax = fullBranch.requireValue(MaxMagOffFaultBranchNode.class).getMaxMagOffFault();
		
		IncrementalMagFreqDist refMFD = FaultSysTools.initEmptyMFD(OVERALL_MMIN, mMax+0.1);
		
		IncrementalMagFreqDist totalGR = rateBranch.build(seisRegion, TectonicRegionType.ACTIVE_SHALLOW,
				fullBranch, refMFD, refMFD.getX(refMFD.getClosestXIndex(mMax-0.001)));
		
		GriddedGeoDataSet pdf = NSHM27_SeisPDF_Loader.load2D(seisRegion, TectonicRegionType.ACTIVE_SHALLOW, decluster, smooth);
		
		return buildCrustalGridSourceProv(seisRegion, sol, totalGR, pdf);
	}
	
	public static GridSourceList buildCrustalGridSourceProv(NSHM27_SeismicityRegions seisReg, FaultSystemSolution sol,
			IncrementalMagFreqDist totalGR, GriddedGeoDataSet pdf)  throws IOException {
		
		GriddedRegion gridReg = pdf.getRegion();

		// focal mechanisms
		WeightedList<FocalMech> mechs = seisReg == NSHM27_SeismicityRegions.AMSAM ? CRUSTAL_MECHS_AMSAM : CRUSTAL_MECHS_GNMI;
		Preconditions.checkState(mechs.isNormalized());
		double fractSS = mechs.getWeight(FocalMech.STRIKE_SLIP);
		double fractRev = mechs.getWeight(FocalMech.REVERSE);
		double fractNorm = mechs.getWeight(FocalMech.NORMAL);
		double[] fractStrikeSlip = new double[gridReg.getNodeCount()];
		double[] fractReverse = new double[gridReg.getNodeCount()];
		double[] fractNormal = new double[gridReg.getNodeCount()];
//		checkCalcCrustalFaultCategories();
		double[] pdfVals = new double[pdf.size()];
		int numFilteredOut = 0;
		double weightFilteredOut = 0;
		double m5Rate = totalGR.getCumRate(totalGR.getClosestXIndex(5.05));
		for (int i=0; i<fractStrikeSlip.length; i++) {
			// these moment fractions from the crustal DM
			fractStrikeSlip[i] = fractSS;
			fractReverse[i] = fractRev;
			fractNormal[i] = fractNorm;
			pdfVals[i] = pdf.get(i);
			if (MIN_RATE_THRESHOLD > 0d && pdfVals[i]*m5Rate < MIN_RATE_THRESHOLD) {
				numFilteredOut++;
				weightFilteredOut += pdfVals[i];
				pdfVals[i] = 0d;
			}
		}
		if (numFilteredOut > 0) {
			System.out.println("Filtered out "+numFilteredOut+"/"+pdf.size()+" crustal locations (fract="
					+weightFilteredOut+") with rates < "+MIN_RATE_THRESHOLD);
			double scalar = 1d/(1d-weightFilteredOut);
			for (int i=0; i<pdfVals.length; i++)
				pdfVals[i] *= scalar;
		}
		
		FiniteRuptureConverter finiteRupConv = new NSHM23_WUS_FiniteRuptureConverter();
		if (ADJUST_CRUSTAL_DEPTHS_TO_BATHYMETRY)
			finiteRupConv = new BathymetryModFiniteRupConverter(loadBathymetry(seisReg), finiteRupConv);
		if (sol == null) {
			NoFaultMFDGridProv mfdProv = new NoFaultMFDGridProv(gridReg, TectonicRegionType.ACTIVE_SHALLOW,
					totalGR, pdfVals, fractStrikeSlip, fractReverse, fractNormal);
			return GridSourceList.convert(mfdProv, null, finiteRupConv);
		} else {
			FaultCubeAssociations cubeAssociations = sol.getRupSet().requireModule(FaultCubeAssociations.class);
			Preconditions.checkState(gridReg.equals(cubeAssociations.getRegion()));
			
			SeisDepthDistribution seisDepthDistribution = new SeisDepthDistribution();
			double delta=2;
			HistogramFunction binnedDepthDistFunc = new HistogramFunction(1d, 12,delta);
			for(int i=0;i<binnedDepthDistFunc.size();i++) {
				double prob = seisDepthDistribution.getProbBetweenDepths(binnedDepthDistFunc.getX(i)-delta/2d,binnedDepthDistFunc.getX(i)+delta/2d);
				binnedDepthDistFunc.set(i,prob);
			}
			
			NucleationPDF_3D pdf3D = new CrustalGridSourceBuilder.DepthDistAnd2D_PDF_NucleationPDF(
					cubeAssociations.getCubedGriddedRegion(), binnedDepthDistFunc, pdfVals);
			// no spatial-dependence of regional rate balancing
			RuptureRateBalancingModel rateBalancingModel = new CrustalGridSourceBuilder.UniformRateBalancingModel();
//			// on-fault can't reduce seismicity-based PDF at any mag
//			NearFaultCarveOutModel nearFaultCarveout = new CrustalGridSourceBuilder.NearFaultCarveGriddedRateFloor();
			// retain gridded above supra-mmax
			NearFaultCarveOutModel nearFaultCarveout = new CrustalGridSourceBuilder.NearFaultCarveOutInSupraRange();
			
			RuptureBuilder rupBuilder = new CrustalGridSourceBuilder.SingleRupPerMechRuptureBuilder(
					finiteRupConv, gridReg, fractStrikeSlip, fractNormal, fractReverse, new double[pdfVals.length], OVERALL_MMIN);
			return CrustalGridSourceBuilder.build(sol, totalGR, cubeAssociations, pdf3D, rateBalancingModel, nearFaultCarveout, rupBuilder);
		}
	}
	
	private static class NoFaultMFDGridProv extends NSHM23_AbstractGridSourceProvider.Abstract {
		
		private GriddedRegion gridReg;
		private TectonicRegionType trt;
		private IncrementalMagFreqDist totalGR;
		private double[] pdf;
		private double[] fractStrikeSlip;
		private double[] fractReverse;
		private double[] fractNormal;

		public NoFaultMFDGridProv(GriddedRegion gridReg, TectonicRegionType trt, IncrementalMagFreqDist totalGR,
				double[] pdf, double[] fractStrikeSlip, double[] fractReverse, double[] fractNormal) {
			this.gridReg = gridReg;
			this.trt = trt;
			this.totalGR = totalGR;
			this.pdf = pdf;
			this.fractStrikeSlip = fractStrikeSlip;
			this.fractReverse = fractReverse;
			this.fractNormal = fractNormal;
		}

		@Override
		public TectonicRegionType getTectonicRegionType(int gridIndex) {
			return trt;
		}

		@Override
		public MFDGridSourceProvider newInstance(Map<Integer, IncrementalMagFreqDist> nodeSubSeisMFDs,
				Map<Integer, IncrementalMagFreqDist> nodeUnassociatedMFDs, double[] fracStrikeSlip, double[] fracNormal,
				double[] fracReverse, TectonicRegionType[] trts) {
			throw new IllegalStateException();
		}

		@Override
		public IncrementalMagFreqDist getMFD_Unassociated(int gridIndex) {
			IncrementalMagFreqDist mfd = this.totalGR.deepClone();
			mfd.scale(pdf[gridIndex]);
			return mfd;
		}

		@Override
		public IncrementalMagFreqDist getMFD_SubSeisOnFault(int gridIndex) {
			return null;
		}

		@Override
		public GriddedRegion getGriddedRegion() {
			return gridReg;
		}

		@Override
		public double getFracStrikeSlip(int gridIndex) {
			return fractStrikeSlip[gridIndex];
		}

		@Override
		public double getFracReverse(int gridIndex) {
			return fractReverse[gridIndex];
		}

		@Override
		public double getFracNormal(int gridIndex) {
			return fractNormal[gridIndex];
		}

		@Override
		public void scaleAll(double[] valuesArray) {
			throw new IllegalStateException();
		}

		@Override
		public String getName() {
			return "No-Faults MFD";
		}

		@Override
		protected PointSource buildSource(int gridIndex, IncrementalMagFreqDist mfd, double duration,
				GriddedSeismicitySettings gridSourceSettings) {
			throw new IllegalStateException();
		}
		
	}
	
	private static class BathymetryModFiniteRupConverter implements FiniteRuptureConverter {
		
		private GriddedGeoDataSet bathymetry;
		private FiniteRuptureConverter conv;
		private int precisionScale;

		public BathymetryModFiniteRupConverter(GriddedGeoDataSet bathymetry, FiniteRuptureConverter conv) {
			this(bathymetry, conv, 0);
		}

		public BathymetryModFiniteRupConverter(GriddedGeoDataSet bathymetry, FiniteRuptureConverter conv, int precisionScale) {
			this.bathymetry = bathymetry;
			this.conv = conv;
			this.precisionScale = precisionScale;
		}

		@Override
		public GriddedRupture buildFiniteRupture(int gridIndex, Location loc, double magnitude, double rate,
				FocalMech focalMech, TectonicRegionType trt, int[] associatedSections, double[] associatedSectionFracts,
				GriddedRupturePropertiesCache cache) {
			double bathyDepth = Double.max(0d, Precision.round(bathymetry.get(gridIndex), precisionScale));
			
			GriddedRupture rup = conv.buildFiniteRupture(gridIndex, loc, magnitude, rate, focalMech, trt,
					associatedSections, associatedSectionFracts, cache);
			if (bathyDepth > 0d) {
				// push it down below the local bathymetry
				GriddedRuptureProperties origProps = rup.properties;
				double upperDepth = bathyDepth + origProps.upperDepth;
				double lowerDepth = bathyDepth + origProps.lowerDepth;
				double hypoDepth = bathyDepth + origProps.hypocentralDepth;
				GriddedRuptureProperties modProps = new GriddedRuptureProperties(
						origProps.magnitude, origProps.rake, origProps.dip, origProps.strike, origProps.strikeRange,
						upperDepth, lowerDepth, origProps.length, hypoDepth,
						origProps.hypocentralDAS, origProps.tectonicRegionType);
				if (cache != null)
					modProps = cache.getCached(modProps);
				rup = new GriddedRupture(gridIndex, loc, modProps, rate,
						rup.associatedSections, rup.associatedSectionFracts);
			}
			return rup;
		}
		
	}
	
	public static GridSourceList buildVolcanicGridSourceList(LogicTreeBranch<?> fullBranch, NSHM27_SeismicityRegions seisRegion) throws IOException {
		System.out.println("Building volcanic GridSourceList for "+seisRegion);
		Preconditions.checkState(seisRegion == NSHM27_SeismicityRegions.AMSAM, "Volcanic only for AmSam");
		
		IncrementalMagFreqDist refMFD = FaultSysTools.initEmptyMFD(OVERALL_MMIN, NSHM27_VolcanicSeisRateModel.M_MAX+0.1);
		NSHM27_VolcanicSeisRateModel rateModel = fullBranch.requireValue(NSHM27_VolcanicSeisRateModel.class);
		IncrementalMagFreqDist mfd = rateModel.build(seisRegion, refMFD);
		
		GriddedGeoDataSet pdf = NSHM27_SeisPDF_Loader.loadVolcanic(seisRegion);
		
		Preconditions.checkState(Precision.equals(pdf.getSumZ(), 1d, 1e-10));
		GriddedRegion gridReg = pdf.getRegion();
		
		int assocID = AMSAM_VOLCANIC_ASSOC_ID;
		final int[] assocIDarray = {assocID};
		final double[] assocFractArray = {1d};
		GriddedRupturePropertiesCache propsCache = new GriddedRupturePropertiesCache();
		
		GriddedGeoDataSet bathymetry = loadBathymetry(seisRegion);
		Preconditions.checkState(gridReg.equalsRegion(bathymetry.getRegion()));
		
		WeightedList<FocalMech> mechs = VOLCANIC_MECHS_AMSAM;
		Preconditions.checkState(mechs.isNormalized());
		
		// center of the volcanic events, relative to bathymetry
		double relDepth = 10d;
		double maxDDW = 10;
		WC1994_MagLengthRelationship wc94 = new WC1994_MagLengthRelationship();
		
		double[] pdfVals = new double[pdf.size()];
		int numFilteredOut = 0;
		double weightFilteredOut = 0;
		double totalRate = mfd.calcSumOfY_Vals();
		for (int i=0; i<pdfVals.length; i++) {
			pdfVals[i] = pdf.get(i);
			if (MIN_RATE_THRESHOLD > 0d && pdfVals[i]*totalRate < MIN_RATE_THRESHOLD) {
				numFilteredOut++;
				weightFilteredOut += pdfVals[i];
				pdfVals[i] = 0d;
			}
		}
		if (numFilteredOut > 0) {
			System.out.println("Filtered out "+numFilteredOut+"/"+pdf.size()+" volcanic locations (fract="
					+weightFilteredOut+") with rates < "+MIN_RATE_THRESHOLD);
			double scalar = 1d/(1d-weightFilteredOut);
			for (int i=0; i<pdfVals.length; i++)
				pdfVals[i] *= scalar;
		}
		
		List<List<GriddedRupture>> ruptureLists = new ArrayList<>(pdf.size());
		int rupCount = 0;
		int nodeCount = 0;
		double sumRate = 0d;
		for (int n=0; n<pdf.size(); n++) {
			List<GriddedRupture> rupList = null;
			if (pdfVals[n] > 0d) {
				nodeCount++;
				Location loc = pdf.getLocation(n);
				rupList = new ArrayList<>();
				for (int m=0; m<mfd.size(); m++) {
					double magRate = mfd.getY(m);
					if (magRate > 0d) {
						double mag = mfd.getX(m);
						for (WeightedValue<FocalMech> mech : mechs) {
							double rake = mech.value.rake();
							double dip = mech.value.dip();
							
							double bathyDepth = Precision.round(bathymetry.get(n), 0);
							double length = wc94.getMedianLength(mag);
							// square up to max DDW (should never hit that for mag's we'll encounter)
							double ddw = Math.min(length, maxDDW);
							// vertical component of the width
							double vertW = Math.sin(Math.toRadians(dip)) * ddw;
							// put the middle of the rupture at the relative depth to local bathymetry
							// except if the finite surface would extend above that, in which case push it down further
							double hypoDepth = bathyDepth + Math.max(relDepth, 0.5*vertW);
							double upper = hypoDepth - 0.5*vertW;
							double lower = hypoDepth + 0.5*vertW;
							
							GriddedRuptureProperties props = propsCache.getCached(new GriddedRupturePropertiesBuilder()
									.magnitude(mag)
									.strike(Double.NaN)
									.dip(dip)
									.rake(rake)
									.length(length)
									.hypocentralDepth(hypoDepth)
									.lowerDepth(lower).upperDepth(upper)
									.tectonicRegionType(TectonicRegionType.VOLCANIC)
									.build());
							double rupRate = magRate * pdfVals[n] * mech.weight;
							sumRate += rupRate;
							rupCount++;
							rupList.add(new GriddedRupture(n, loc, props, rupRate, assocIDarray, assocFractArray));
						}
					}
				}
			}
			ruptureLists.add(rupList);
		}
		Preconditions.checkState(Precision.equals(sumRate, totalRate, 1e-10));
		
		System.out.println("Built "+rupCount+" volcanic ruptures on "+nodeCount+"/"+pdf.size()+" nodes");
		
		return new GridSourceList.Precomputed(pdf.getRegion(), TectonicRegionType.VOLCANIC, ruptureLists);
	}
	
	public static GridSourceList buildCombinedGridSourceProv(GridSourceList interfaceProv,
			GridSourceList intraslabProv, GridSourceList crustalProv) {
		return buildCombinedGridSourceProv(interfaceProv, intraslabProv, crustalProv, null);
	}
	
	public static GridSourceList buildCombinedGridSourceProv(GridSourceList interfaceProv,
			GridSourceList intraslabProv, GridSourceList crustalProv, GridSourceList volcanicProv) {
		Preconditions.checkState(interfaceProv.getGriddedRegion().equals(intraslabProv.getGriddedRegion()));
		Preconditions.checkState(interfaceProv.getGriddedRegion().equals(crustalProv.getGriddedRegion()));
		
		if (volcanicProv == null) {
			return GridSourceList.combine(interfaceProv, intraslabProv, crustalProv);
		} else {
			Preconditions.checkState(interfaceProv.getGriddedRegion().equals(volcanicProv.getGriddedRegion()));
			return GridSourceList.combine(interfaceProv, intraslabProv, crustalProv, volcanicProv);
		}
	}
	
	public static void main(String[] args) throws IOException {
//		plotInterfaceDepthStrikeData(NSHM27_SeismicityRegions.AMSAM, new File("/tmp"));
//		plotInterfaceDepthStrikeData(NSHM27_SeismicityRegions.GNMI, new File("/tmp"));
		ModuleArchive.VERBOSE_DEFAULT = false;
		
		System.out.println("Rediscr depths:");
		
		File invDir = new File("/data/kevin/nshm23/batch_inversions/");
		
//		FaultSystemSolution interfaceSol = FaultSystemSolution.load(new File(invDir,
//				"2026_03_20-nshm26-gnmi-GNMI_V1_DOUBLE_TAPER_LOW_COUPLING_LogA_C4p0_SECTION_SPECIFIC_ONE_High_AVERAGE_AVERAGE/solution.zip"));
//		NSHM27_SeismicityRegions seisReg = NSHM27_SeismicityRegions.GNMI;
//		FaultSystemSolution crustalSol = FaultSystemSolution.load(new File(invDir,
//				"2026_03_20-nshm26-gnmi-AVERAGE_LogA_C4p2_Middle_Average_AVERAGE_AVERAGE/solution.zip"));
		
		FaultSystemSolution interfaceSol = FaultSystemSolution.load(new File(invDir,
				"2026_11_06-nshm27-AMSAM-8192samples-sobol_scrambled/results_branch_averaged_simplified.zip"));
		NSHM27_SeismicityRegions seisReg = NSHM27_SeismicityRegions.AMSAM;
		FaultSystemSolution crustalSol = null;
		
		LogicTreeBranch<LogicTreeNode> branch = NSHM27_LogicTree.buildDefault(seisReg, TectonicRegionType.SUBDUCTION_INTERFACE, false);
//		LogicTreeBranch<LogicTreeNode> branch = interfaceSol.requireModule(LogicTreeBranch.class);
		doPreGridBuildHook(interfaceSol, branch);
		NSHM27_InterfaceFaultModels fm = branch.requireValue(NSHM27_InterfaceFaultModels.class);
		GridSourceList interfaceProv = buildInterfaceGridSourceList(interfaceSol, branch, seisReg);
		long interfaceRupCount = 0;
		for (int l=0; l<interfaceProv.getNumLocations(); l++)
			interfaceRupCount += interfaceProv.getRuptures(TectonicRegionType.SUBDUCTION_INTERFACE, l).size();
		System.out.println("Built "+interfaceRupCount+" interface ruptures for "+seisReg);
		
		branch = NSHM27_LogicTree.buildDefault(seisReg, TectonicRegionType.SUBDUCTION_SLAB, false);
		for (int l=0; l<branch.size(); l++) {
			LogicTreeLevel<?> level = branch.getLevel(l);
			if (level instanceof MaxMagOffFaultBranchNode.FixedValueLevel) {
				((MaxMagOffFaultBranchNode.FixedValueLevel)level).setValue(8.5d);
				branch.setValue(l, level.getNodes().get(0));
				System.out.println("Set slab Mmax to "+branch.getValue(l).getName());
			}
		}
		GridSourceList intraslabProv = buildIntraslabGridSourceList(branch, seisReg);
		long slabRupCount = 0;
		for (int l=0; l<intraslabProv.getNumLocations(); l++)
			slabRupCount += intraslabProv.getRuptures(TectonicRegionType.SUBDUCTION_SLAB, l).size();
		System.out.println("Built "+slabRupCount+" slab ruptures for "+seisReg);
		
		if (crustalSol != null) {
			branch = crustalSol.requireModule(LogicTreeBranch.class);
			doPreGridBuildHook(crustalSol, branch);
		} else {
			branch = NSHM27_LogicTree.buildDefault(seisReg, TectonicRegionType.ACTIVE_SHALLOW, false);
		}
		for (int l=0; l<branch.size(); l++) {
			LogicTreeLevel<?> level = branch.getLevel(l);
			if (level instanceof MaxMagOffFaultBranchNode.FixedValueLevel) {
				((MaxMagOffFaultBranchNode.FixedValueLevel)level).setValue(8.5d);
				branch.setValue(l, level.getNodes().get(0));
				System.out.println("Set crustal Mmax to "+branch.getValue(l).getName());
			}
		}
		GridSourceList crustalProv = buildCrustalGridSourceProv(crustalSol, branch, seisReg);
		long crustalRupCount = 0;
		for (int l=0; l<crustalProv.getNumLocations(); l++)
			crustalRupCount += crustalProv.getRuptures(TectonicRegionType.ACTIVE_SHALLOW, l).size();
		System.out.println("Built "+crustalRupCount+" crustal ruptures for "+seisReg);
		
		GridSourceList combProv;
		if (seisReg == NSHM27_SeismicityRegions.AMSAM) {
			GridSourceList volcanicProv = buildVolcanicGridSourceList(branch, seisReg);
			long volcanicRupCount = 0;
			for (int l=0; l<volcanicProv.getNumLocations(); l++)
				volcanicRupCount += volcanicProv.getRuptures(TectonicRegionType.VOLCANIC, l).size();
			System.out.println("Built "+volcanicRupCount+" volcanic ruptures for "+seisReg);
			GridSourceList withoutVolcProv = buildCombinedGridSourceProv(interfaceProv, intraslabProv, crustalProv);
			combProv = buildCombinedGridSourceProv(interfaceProv, intraslabProv, crustalProv, volcanicProv);
			int gridIndex = combProv.getGriddedRegion().indexForLocation(new Location(-14, 188));
			System.out.println("Orig fractNorm near Samoa:\t"+withoutVolcProv.getFracNormal(gridIndex));
			System.out.println("Volc fractNorm near Samoa:\t"+volcanicProv.getFracNormal(gridIndex));
			System.out.println("Comb fractNorm near Samoa:\t"+combProv.getFracNormal(gridIndex));
		} else {
			combProv = buildCombinedGridSourceProv(interfaceProv, intraslabProv, crustalProv);
		}
		
		interfaceSol.setGridSourceProvider(combProv);
		
		fm.attachDefaultModules(interfaceSol.getRupSet());
		interfaceSol.write(new File("/tmp/"+seisReg.name()+"_test_gridded_sol.zip"));
	}
}
