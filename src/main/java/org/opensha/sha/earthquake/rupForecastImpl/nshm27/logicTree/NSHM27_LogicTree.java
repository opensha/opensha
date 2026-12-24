package org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.opensha.commons.data.sampling.DimensionSubsetPointSet;
import org.opensha.commons.data.sampling.PointSet;
import org.opensha.commons.data.sampling.SamplingDimension;
import org.apache.commons.numbers.core.Precision;
import org.apache.commons.statistics.distribution.ContinuousDistribution;
import org.apache.commons.statistics.distribution.TruncatedNormalDistribution;
import org.apache.commons.statistics.distribution.UniformContinuousDistribution;
import org.opensha.commons.logicTree.LogicTree;
import org.opensha.commons.logicTree.LogicTreeBranch;
import org.opensha.commons.logicTree.LogicTreeLevel;
import org.opensha.commons.logicTree.LogicTreeLevel.RandomLevel;
import org.opensha.commons.logicTree.sampling.SamplingMethod;
import org.opensha.commons.logicTree.sampling.SamplingMethod.PreparedPointSet;
import org.opensha.commons.logicTree.sampling.SamplingPointSetLayout;
import org.opensha.commons.logicTree.sampling.LogicTreePointSetMapper;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.commons.logicTree.TectonicRegionBranchTreeNode;
import org.opensha.commons.util.RandomSeedUtils;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemRupSet;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemSolution;
import org.opensha.sha.earthquake.faultSysSolution.util.MaxMagOffFaultBranchNode;
import org.opensha.sha.earthquake.faultSysSolution.util.MaxRuptureLengthBranchNode;
import org.opensha.sha.earthquake.nshmp.seismicity.SeismicityRateFileLoader.PureGR;
import org.opensha.sha.earthquake.rupForecastImpl.nshm23.logicTree.NSHM23_ScalingRelationships;
import org.opensha.sha.earthquake.rupForecastImpl.nshm23.logicTree.NSHM23_SegmentationModels;
import org.opensha.sha.earthquake.rupForecastImpl.nshm23.logicTree.SectionSupraSeisBValues;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.gmc.NSHM27_GMM_EpistemicModels;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.gmc.NSHM27_GMMs;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_RegionLoader;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_RegionLoader.NSHM27_SeismicityRegions;
import org.opensha.sha.earthquake.rupForecastImpl.prvi25.logicTree.PRVI25_SubductionScalingRelationships;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Preconditions;

public class NSHM27_LogicTree {
	
	/*
	 * Subduction interface branch levels (FSS and gridded)
	 * missing/TODO:
	 * 
	 * * option to use observed seismicity b-value?
	 * * and maybe obs seis rate as well?
	 */
	public static final LogicTreeLevel<NSHM27_InterfaceFaultModels> INTERFACE_FM =
			LogicTreeLevel.forEnum(NSHM27_InterfaceFaultModels.class, "Interface fault model", "InterfaceFM");
	public static final LogicTreeLevel<NSHM27_InterfaceCouplingDepthModels> INTERFACE_DEPTH_COUPLING =
			LogicTreeLevel.forEnum(NSHM27_InterfaceCouplingDepthModels.class, "Interface depth coupling taper", "InterfaceDepthCoupling");
	public static final LogicTreeLevel<NSHM27_InterfaceDeformationModels.Aggregated> INTERFACE_AGG_DM =
			LogicTreeLevel.forEnum(NSHM27_InterfaceDeformationModels.Aggregated.class, "Interface aggregated deformation model", "InterfaceAggDM");
	public static final LogicTreeLevel<PRVI25_SubductionScalingRelationships> INTERFACE_SCALE = 
			LogicTreeLevel.forEnum(PRVI25_SubductionScalingRelationships.class, "Interface scaling relationship", "InterfaceScale");
	public static final LogicTreeLevel<NSHM27_InterfaceSeismicityMomentReduction> INTERFACE_SEIS_MOMENT_REDUCTION =
			LogicTreeLevel.forEnum(NSHM27_InterfaceSeismicityMomentReduction.class,
					"Interface seismicity moment reduction", "InterfaceSeisMomentReduction");
	public static final LogicTreeLevel<NSHM27_InterfaceMFDModel> INTERFACE_MFD_MODEL =
			LogicTreeLevel.forEnum(NSHM27_InterfaceMFDModel.class,
					"Interface MFD model", "InterfaceMFDModel");
	public static final LogicTreeLevel<NSHM27_InterfaceMinSubSects> INTERFACE_MIN_SUB_SECTS =
			LogicTreeLevel.forEnum(NSHM27_InterfaceMinSubSects.class, "Interface minimum subsection count", "InterfaceMinSubSects");
	public static final LogicTreeLevel<NSHM27_SeisBValueMethod> SEIS_B_VALUE_METHOD =
			LogicTreeLevel.forEnum(NSHM27_SeisBValueMethod.class, "Seismicity b-value method", "SeisBMethod");
	public static ContinuousDistribution getInterfaceBDist(NSHM27_SeismicityRegions seisReg) {
		PureGR gr = (PureGR)NSHM27_SeisRateModelBranch.loadMixtureRateModel(seisReg,
				TectonicRegionType.SUBDUCTION_INTERFACE, NSHM27_SeisBValueMethod.UNION_WIDE).getMeanRecord();
		return UniformContinuousDistribution.of(0.5d, gr.b);
	}

	public static final double INTERFACE_MAX_LEN_SINGLE_DEFAULT = 750d;
	public static ContinuousDistribution getInterfaceLMax(NSHM27_SeismicityRegions seisReg) {
//		// alpha model
//		return UniformContinuousDistribution.of(1000d, 1500d);
		
		return switch (seisReg) {
		case AMSAM:
			// Tonga
			// Corresponds to: M8.67-9.24 (on middle scaling branch)
			// Justification:
			// 		Lower: super-high slip rate patch is ~300 km long (from ~175-475 in the length map)
			// 		Upper: total length in our model is ~1100 km which is still shorter than Sumatra (~1300 km)
			yield UniformContinuousDistribution.of(300d, 1100d);
		case GNMI:
			// Mariana
			// Corresponds to: M8.43-9.09 (on middle scaling branch)
			// Justification:
			// 		Lower: highest slip rate patch is ~200 km long (from ~1075-1275 in the length map)
			// 		Upper: whole coupled patch excluding the 0.04 coupling section is ~900 km long (from ~825-1719 in the length map)
			yield UniformContinuousDistribution.of(200d, 900d);
		default:
			throw new IllegalArgumentException("Unexpected value: " + seisReg);
		};
	}
	
	/*
	 * Subduction intraslab branch levels (gridded)
	 * missing/TODO:
	 */
	public static final double INTRASLAB_MMAX_OFF_SINGLE_DEFAULT = 8;
	public static final ContinuousDistribution INTRASLAB_MMAX_OFF_DIST = TruncatedNormalDistribution.of(8, 0.2, 7.45, 8.55);
	
	/*
	 * Crustal branch levels (FSS & gridded)
	 * missing/TODO:
	 */
	public static final LogicTreeLevel<NSHM27_CrustalFaultModels> CRUSTAL_FM =
			LogicTreeLevel.forEnum(NSHM27_CrustalFaultModels.class, "Crustal fault model", "CrustalFM");
	public static final LogicTreeLevel<NSHM27_CrustalDeformationModels.Aggregated> CRUSTAL_AGG_DM =
			LogicTreeLevel.forEnum(NSHM27_CrustalDeformationModels.Aggregated.class, "Crustal aggregated deformation model", "CrustalAggDM");
	public static final LogicTreeLevel<NSHM23_ScalingRelationships> CRUSTAL_SCALE =
			LogicTreeLevel.forEnum(NSHM23_ScalingRelationships.class, "Crustal scaling relationship", "CrustalScale");
	public static final LogicTreeLevel<NSHM23_SegmentationModels> SEG =
			LogicTreeLevel.forEnum(NSHM23_SegmentationModels.class, "Crustal segmentation model", "CrustalSegModel");
	public static final double CRUSTAL_B_SINGLE_DEFAULT = 0.5d;
	public static final ContinuousDistribution CRUSTAL_B_DIST = UniformContinuousDistribution.of(0d, 1d);
	public static final double CRUSTAL_MMAX_OFF_SINGLE_DEFAULT = 7.6;
	public static final ContinuousDistribution CRUSTAL_MMAX_OFF_DIST = TruncatedNormalDistribution.of(7.6, 0.134, 7.15, 8.05);

	public static List<LogicTreeLevel<? extends LogicTreeNode>> buildLevels(NSHM27_SeismicityRegions seisReg,
			TectonicRegionType trt, boolean sampled) {
		return buildLevels(seisReg, trt, sampled, true, true, true);
	}
	
	public static List<LogicTreeLevel<? extends LogicTreeNode>> buildLevels(NSHM27_SeismicityRegions seisReg,
			TectonicRegionType trt, boolean sampled, boolean inversion, boolean gridded, boolean includeCommon) {
		List<LogicTreeLevel<? extends LogicTreeNode>> levels = new ArrayList<>();
		if (includeCommon)
			levels.addAll(buildCommonLevels());
		
		levels.add(new NSHM27_ModelRegimeNode.Level(seisReg, trt));
		
		String trtName = NSHM27_RegionLoader.getNameForTRT(trt);
		
		// inversion
		if (inversion) {
		String inversionBName = sampled ? trtName+" inversion b-value samples" : trtName+" inversion Fixed b-value";
		String inversionBShortName = sampled ? trtName+"-bSamples" : trtName+"-FixedB";
			if (trt == TectonicRegionType.SUBDUCTION_INTERFACE) {
				levels.add(INTERFACE_FM);
				levels.add(INTERFACE_DEPTH_COUPLING);
				if (sampled)
					levels.add(new NSHM27_InterfaceDeformationModels.SamplingLevel());
				else
					levels.add(INTERFACE_AGG_DM);
				if (sampled)
					levels.add(new NSHM27_InterfaceMFDModel.SamplingLevel(getInterfaceBDist(seisReg)));
				else
					levels.add(INTERFACE_MFD_MODEL);
				levels.add(INTERFACE_SEIS_MOMENT_REDUCTION);
				levels.add(INTERFACE_SCALE);
				levels.add(INTERFACE_MIN_SUB_SECTS);
				if (sampled)
					levels.add(new MaxRuptureLengthBranchNode.DistributionSamplingLevel(
							"Interface maximum rupture length", "Interface Max. Len.", getInterfaceLMax(seisReg)));
				else
					levels.add(new MaxRuptureLengthBranchNode.FixedValueLevel(
							"Interface maximum rupture length", "Interface Max. Len.", INTERFACE_MAX_LEN_SINGLE_DEFAULT));
			} else if (trt == TectonicRegionType.ACTIVE_SHALLOW && seisReg == NSHM27_SeismicityRegions.GNMI) {
				// have crustal on-fault
				levels.add(CRUSTAL_FM);
				if (sampled)
					levels.add(new NSHM27_CrustalDeformationModels.SamplingLevel());
				else
					levels.add(CRUSTAL_AGG_DM);
				levels.add(CRUSTAL_SCALE);
				if (sampled)
					levels.add(new SectionSupraSeisBValues.DistributionSamplingLevel(inversionBName, inversionBShortName, CRUSTAL_B_DIST));
				else
					levels.add(new SectionSupraSeisBValues.FixedValueLevel(inversionBName, inversionBShortName, CRUSTAL_B_SINGLE_DEFAULT));
				levels.add(SEG);
			}
		}
		
		// gridded
		if (gridded) {
			int seisLevelsStart = levels.size();
			if (sampled) {
				// epoch catalogs are only for sampled pairs
				NSHM27_SeisRateModelEpochCatalog epochCatalog = NSHM27_SeisRateModelEpochCatalog.load(seisReg, trt);
				levels.add(new NSHM27_SeisRateModelEpoch.Level(epochCatalog));
				levels.add(new NSHM27_SeisRateModelSamples(epochCatalog));
			} else {
				// rate models must use the mixture models (we don't have individual epoch rate model files)
				levels.add(LogicTreeLevel.forEnum(NSHM27_SeisRateModelBranch.class,
						NSHM27_RegionLoader.getNameForTRT(trt)+" rate model branch",
						NSHM27_RegionLoader.getNameForTRT(trt)+"Branch"));
			}
			levels.add(LogicTreeLevel.forEnum(NSHM27_DeclusteringAlgorithms.class,
					NSHM27_RegionLoader.getNameForTRT(trt)+" declustering algorithm",
					NSHM27_RegionLoader.getNameForTRT(trt)+"-Decluster"));
			levels.add(LogicTreeLevel.forEnum(NSHM27_SeisSmoothingAlgorithms.class,
					NSHM27_RegionLoader.getNameForTRT(trt)+" smoothing kernel",
					NSHM27_RegionLoader.getNameForTRT(trt)+"-Smooth"));
			if (trt != TectonicRegionType.SUBDUCTION_INTERFACE) {
				// these only affect inversion if subduction interface
				for (int i=seisLevelsStart; i<levels.size(); i++) {
					LogicTreeLevel<? extends LogicTreeNode> level = levels.get(i);
					level.overrideIndividualAffected(FaultSystemRupSet.SECTS_FILE_NAME, false);
					level.overrideIndividualAffected(FaultSystemSolution.RATES_FILE_NAME, false);
				}
			}

			String mMaxName = sampled ? trtName+" off fault Mmax samples" : trtName+" fixed off fault Mmax";
			String mMaxShortName = sampled ? trtName+"-MmaxOffSamples" : trtName+"-FixedMmaxOff";
			if (trt == TectonicRegionType.ACTIVE_SHALLOW) {
				if (sampled)
					levels.add(new MaxMagOffFaultBranchNode.DistributionSamplingLevel(mMaxName, mMaxShortName, trt, CRUSTAL_MMAX_OFF_DIST));
				else
					levels.add(new MaxMagOffFaultBranchNode.FixedValueLevel(mMaxName, mMaxShortName, trt, CRUSTAL_MMAX_OFF_SINGLE_DEFAULT));
				if (seisReg == NSHM27_SeismicityRegions.AMSAM) {
					// add Volcanic, which we include on the crustal logic tree
					if (sampled)
						levels.add(new NSHM27_VolcanicSeisRateModel.Samples(seisReg));
					else
						levels.add(LogicTreeLevel.forEnum(NSHM27_VolcanicSeisRateModel.Branches.class,
								"Volcanic rate model branch", "VolcanicRateBranch"));
				}
			} else if (trt == TectonicRegionType.SUBDUCTION_SLAB) {
				if (sampled)
					levels.add(new MaxMagOffFaultBranchNode.DistributionSamplingLevel(mMaxName, mMaxShortName, trt, INTRASLAB_MMAX_OFF_DIST));
				else
					levels.add(new MaxMagOffFaultBranchNode.FixedValueLevel(mMaxName, mMaxShortName, trt, INTRASLAB_MMAX_OFF_SINGLE_DEFAULT));
			}
		}
		return levels;
	}

	public static List<LogicTreeLevel<? extends LogicTreeNode>> buildCommonLevels() {
		return new ArrayList<>(List.of(SEIS_B_VALUE_METHOD));
	}
	
	public static LogicTreeBranch<LogicTreeNode> buildDefault(NSHM27_SeismicityRegions seisReg,
			TectonicRegionType trt, boolean sampled) {
		List<LogicTreeLevel<? extends LogicTreeNode>> levels = buildLevels(seisReg, trt, sampled);
		LogicTreeBranch<LogicTreeNode> branch = new LogicTreeBranch<>(levels);
		
		int regineIndex = branch.getLevelTypeIndex(NSHM27_ModelRegimeNode.class);
		
		branch.setValue(regineIndex, levels.get(regineIndex).getNodes().get(0));
		// inversion
		if (trt == TectonicRegionType.SUBDUCTION_INTERFACE) {
			branch.setValue(NSHM27_InterfaceFaultModels.regionDefault(seisReg));
			branch.setValue(NSHM27_InterfaceCouplingDepthModels.DEEP_TAPER);
			if (!sampled)
				branch.setValue(NSHM27_InterfaceDeformationModels.Aggregated.PREF_COUPLING);
			branch.setValue(PRVI25_SubductionScalingRelationships.LOGA_C4p0);
			branch.setValue(NSHM27_InterfaceSeismicityMomentReduction.REGIONAL); // TODO
			if (!sampled)
				branch.setValue(NSHM27_InterfaceMFDModel.INDEPENDENT); // TODO
			branch.setValue(NSHM27_InterfaceMinSubSects.FOUR); // TODO
		} else if (trt == TectonicRegionType.ACTIVE_SHALLOW && seisReg == NSHM27_SeismicityRegions.GNMI) {
			branch.setValue(NSHM27_CrustalFaultModels.GNMI);
			if (!sampled)
				branch.setValue(NSHM27_CrustalDeformationModels.Aggregated.AVERAGE);
			branch.setValue(NSHM23_ScalingRelationships.LOGA_C4p2);
			branch.setValue(NSHM23_SegmentationModels.MID);
		}
		
		// gridded seismicity
		branch.setValue(NSHM27_SeisBValueMethod.UNION_WIDE);
		if (!sampled)
			branch.setValue(NSHM27_SeisRateModelBranch.PREFFERRED);
		branch.setValue(NSHM27_DeclusteringAlgorithms.AVERAGE);
		branch.setValue(NSHM27_SeisSmoothingAlgorithms.AVERAGE);
		if (branch.getLevelTypeIndex(NSHM27_VolcanicSeisRateModel.Branches.class) >= 0)
			branch.setValue(NSHM27_VolcanicSeisRateModel.Branches.PREFFERRED);
		
		// set any fixed values, e.g., b and mmax when not sampled
		for (int i=0; i<levels.size(); i++) {
			LogicTreeNode value = branch.getValue(i);
			if (value == null) {
				LogicTreeLevel<?> level = levels.get(i);
				if (!(level instanceof RandomLevel<?,?>)) {
					// set to max weight
					double maxWeight = 0d;
					LogicTreeNode maxWeightNode = null;
					for (LogicTreeNode node : level.getNodes()) {
						double weight = node.getNodeWeight(branch);
						if (weight > maxWeight) {
							maxWeight = weight;
							maxWeightNode = node;
						}
						if (maxWeightNode == null)
							maxWeightNode = node;
					}
					branch.setValue(maxWeightNode);
				}
			}
		}
		
		return branch;
	}
	
	public static LogicTree<LogicTreeNode> buildLogicTree(NSHM27_SeismicityRegions seisReg, TectonicRegionType trt,
			int numSamples, boolean deterministicSeed, SamplingMethod samplingMethod) {
		
		long seed;
		if (deterministicSeed) {
			List<Integer> seedComponents = new ArrayList<>();
			seedComponents.add(seisReg.name().hashCode());
			seedComponents.add(trt.name().hashCode());
			seedComponents.add(numSamples);
			seed = RandomSeedUtils.uniqueSeedCombination(RandomSeedUtils.getMixed64(seedComponents));
//			System.out.println("Seed components:\t"+seedComponents);
//			System.out.println("Seed:\t"+seed);
		} else {
			seed = new Random().nextLong();
		}
		return buildLogicTree(seisReg, trt, numSamples, seed, samplingMethod);
	}
	
	public static LogicTree<LogicTreeNode> buildLogicTree(NSHM27_SeismicityRegions seisReg, TectonicRegionType trt,
			int numSamples, long seed, SamplingMethod samplingMethod) {
		return buildLogicTree(seisReg, trt, numSamples, seed, samplingMethod, true);
	}
	
	private static LogicTree<LogicTreeNode> buildLogicTree(NSHM27_SeismicityRegions seisReg, TectonicRegionType trt,
			int numSamples, long seed, SamplingMethod samplingMethod, boolean includeCommon) {
		Preconditions.checkState(numSamples > 0);
		List<LogicTreeLevel<? extends LogicTreeNode>> levels = buildLevels(seisReg, trt, true, true, true, includeCommon);
		
		return LogicTree.buildSampled(levels, numSamples, seed, samplingMethod, NSHM27_InterfaceFaultModels.regionDefault(seisReg));
	}
	
	public static LogicTree<LogicTreeNode> buildMultiRegimeTree(NSHM27_SeismicityRegions seisReg,
			int numSamples, boolean deterministicSeed, SamplingMethod samplingMethod) {
		return buildMultiRegimeTree(seisReg, numSamples, deterministicSeed, samplingMethod, -1);
	}

	public static LogicTree<LogicTreeNode> buildMultiRegimeTree(NSHM27_SeismicityRegions seisReg,
			int numSamples, boolean deterministicSeed, SamplingMethod samplingMethod, int storedPointSetDimensions) {
		long seed;
		if (deterministicSeed) {
			List<Integer> seedComponents = new ArrayList<>();
			seedComponents.add(seisReg.name().hashCode());
			seedComponents.add(samplingMethod.name().hashCode());
			seedComponents.add(numSamples);
			seed = RandomSeedUtils.uniqueSeedCombination(RandomSeedUtils.getMixed64(seedComponents));
		} else {
			seed = new Random().nextLong();
		}
		return buildMultiRegimeTree(seisReg, numSamples, seed, samplingMethod, storedPointSetDimensions);
	}
	
	public static LogicTree<LogicTreeNode> buildMultiRegimeTree(NSHM27_SeismicityRegions seisReg,
			int numSamples, long seed, SamplingMethod samplingMethod) {
		return buildMultiRegimeTree(seisReg, numSamples, seed, samplingMethod, -1);
	}

	public static LogicTree<LogicTreeNode> buildMultiRegimeTree(NSHM27_SeismicityRegions seisReg,
			int numSamples, long seed, SamplingMethod samplingMethod, int storedPointSetDimensions) {
		List<LogicTreeLevel<? extends LogicTreeNode>> commonLevels = buildCommonLevels();
		List<LogicTreeLevel<? extends LogicTreeNode>> interfaceLevels = buildLevels(seisReg,
				TectonicRegionType.SUBDUCTION_INTERFACE, true, true, true, false);
		List<LogicTreeLevel<? extends LogicTreeNode>> slabLevels = buildLevels(seisReg,
				TectonicRegionType.SUBDUCTION_SLAB, true, true, true, false);
		List<LogicTreeLevel<? extends LogicTreeNode>> crustalLevels = buildLevels(seisReg,
				TectonicRegionType.ACTIVE_SHALLOW, true, true, true, false);

		LogicTreeNode required = NSHM27_InterfaceFaultModels.regionDefault(seisReg);
		LogicTreePointSetMapper<LogicTreeNode> commonMapper = new LogicTreePointSetMapper<>(commonLevels);
		LogicTreePointSetMapper<LogicTreeNode> interfaceMapper = new LogicTreePointSetMapper<>(interfaceLevels, required);
		LogicTreePointSetMapper<LogicTreeNode> slabMapper = new LogicTreePointSetMapper<>(slabLevels, required);
		LogicTreePointSetMapper<LogicTreeNode> crustalMapper = new LogicTreePointSetMapper<>(crustalLevels, required);
		List<LogicTreePointSetMapper<LogicTreeNode>> mappers = List.of(interfaceMapper, slabMapper, crustalMapper);

		List<SamplingDimension> dimensions = new ArrayList<>();
		dimensions.addAll(commonMapper.getSamplingDimensions());
		for (LogicTreePointSetMapper<LogicTreeNode> mapper : mappers)
			dimensions.addAll(mapper.getSamplingDimensions());
		if (storedPointSetDimensions < 0)
			storedPointSetDimensions = dimensions.size();
		Preconditions.checkArgument(storedPointSetDimensions >= dimensions.size(),
				"Stored point-set dimension count %s is less than mapped dimension count %s",
				storedPointSetDimensions, dimensions.size());
		PreparedPointSet prepared = samplingMethod.prepare(
				numSamples, dimensions, storedPointSetDimensions, seed);
		PointSet mappedPoints = prepared.mappedPointSet();

		int start = 0;
		PointSet commonPoints = DimensionSubsetPointSet.range(mappedPoints, start, start+commonMapper.dimensions());
		LogicTree<LogicTreeNode> commonTree = commonMapper.map(commonPoints);
		commonTree.setSamplingPointSet(commonPoints);
		commonTree.setSamplingParameters(samplingMethod.usesRandomSeed() ? seed : null, 0, samplingMethod);
		start += commonMapper.dimensions();

		List<LogicTree<LogicTreeNode>> trees = new ArrayList<>(mappers.size());
		for (LogicTreePointSetMapper<LogicTreeNode> mapper : mappers) {
			PointSet subset = DimensionSubsetPointSet.range(mappedPoints, start, start+mapper.dimensions());
			LogicTree<LogicTreeNode> subTree = mapper.map(subset);
			subTree.setSamplingPointSet(subset);
			subTree.setSamplingParameters(samplingMethod.usesRandomSeed() ? seed : null, 0, samplingMethod);
			trees.add(subTree);
			start += mapper.dimensions();
		}

		LogicTree<LogicTreeNode> tree = buildMultiRegimeTree(seisReg, commonTree,
				trees.get(0), trees.get(1), trees.get(2));
		tree.setSamplingParameters(samplingMethod.usesRandomSeed() ? seed : null, 0, samplingMethod);
		tree.setSamplingPointSet(prepared.pointSet(), SamplingPointSetLayout.EXPANDED,
				prepared.dimensionIndexes());
		return tree;
	}

	/** Returns the number of dimensions currently mapped by the multi-regime tree. */
	public static int getMultiRegimeSamplingDimensionCount(NSHM27_SeismicityRegions seisReg) {
		int dimensions = buildCommonLevels().size();
		dimensions += buildLevels(seisReg,
				TectonicRegionType.SUBDUCTION_INTERFACE, true, true, true, false).size();
		dimensions += buildLevels(seisReg,
				TectonicRegionType.SUBDUCTION_SLAB, true, true, true, false).size();
		dimensions += buildLevels(seisReg,
				TectonicRegionType.ACTIVE_SHALLOW, true, true, true, false).size();
		return dimensions;
	}
	
	private static LogicTree<LogicTreeNode> buildMultiRegimeTree(NSHM27_SeismicityRegions seisReg,
			LogicTree<LogicTreeNode> commonTree,
			LogicTree<LogicTreeNode> interfaceTree, LogicTree<LogicTreeNode> intraslabTree,
			LogicTree<LogicTreeNode> crustalTree) {
		int numEach = interfaceTree.size();
		double weightEach = 1d/numEach;
		for (LogicTree<?> subTree : List.of(commonTree, interfaceTree, intraslabTree, crustalTree)) {
			Preconditions.checkState(subTree.size() == numEach);
			for (int i=0; i<numEach; i++)
				Preconditions.checkState(Precision.equals(weightEach, subTree.getBranchWeight(i), 1e-10));
		}

		List<LogicTreeLevel<? extends LogicTreeNode>> levels = new ArrayList<>(commonTree.getLevels());
		levels.add(new TectonicRegionBranchTreeNode.Level(TectonicRegionType.SUBDUCTION_INTERFACE, interfaceTree,
				seisReg.getName()+" interface branches", seisReg.name()+"-Interface",
				seisReg.name()+"-Interface Branch", "InterfaceBranch", "InterfaceBranch"));
		levels.add(new TectonicRegionBranchTreeNode.Level(TectonicRegionType.SUBDUCTION_SLAB, intraslabTree,
				seisReg.getName()+" intraslab branches", seisReg.name()+"-Intraslab",
				seisReg.name()+"-Intraslab Branch", "IntraslabBranch", "IntraslabBranch"));
		levels.add(new TectonicRegionBranchTreeNode.Level(TectonicRegionType.ACTIVE_SHALLOW, crustalTree,
				seisReg.getName()+" crustal branches", seisReg.name()+"-Crustal",
				seisReg.name()+"-Crustal Branch", "CrustalBranch", "CrustalBranch"));
		List<LogicTreeBranch<LogicTreeNode>> branches = new ArrayList<>(numEach);
		for (int i=0; i<numEach; i++) {
			List<LogicTreeNode> values = new ArrayList<>(levels.size());
			for (LogicTreeNode commonValue : commonTree.getBranch(i))
				values.add(commonValue);
			for (int l=commonTree.getLevels().size(); l<levels.size(); l++) {
				LogicTreeNode value;
				double weight;
				value = levels.get(l).getNodes().get(i);
				weight = value.getNodeWeight(null);
				Preconditions.checkState(Precision.equals(weightEach, weight, 1e-10));
				values.add(value);
			}
			LogicTreeBranch<LogicTreeNode> branch = new LogicTreeBranch<>(levels, values);
			branch.setOrigBranchWeight(weightEach);
			branches.add(branch);
		}
		LogicTree<LogicTreeNode> combTree = LogicTree.fromExisting(levels, branches);
		return combTree;
	}
	
	/*
	 * GMC branch levels
	 */
	public static LogicTreeLevel<NSHM27_GMMs.Crustal> CRUSTAL_GMM =
			LogicTreeLevel.forEnum(NSHM27_GMMs.Crustal.class, "Crustal GMM", "CrustalGMM");
	public static LogicTreeLevel<NSHM27_GMM_EpistemicModels.Crustal> CRUSTAL_GMM_EPISTEMIC =
			LogicTreeLevel.forEnum(NSHM27_GMM_EpistemicModels.Crustal.class, "Crustal GMM Epistemic Model", "CrustalEpi");
	public static LogicTreeLevel<NSHM27_GMMs.Interface> INTERFACE_GMM =
			LogicTreeLevel.forEnum(NSHM27_GMMs.Interface.class, "Interface GMM", "InterfaceGMM");
	public static LogicTreeLevel<NSHM27_GMM_EpistemicModels.Interface> INTERFACE_GMM_EPISTEMIC =
			LogicTreeLevel.forEnum(NSHM27_GMM_EpistemicModels.Interface.class, "Interface GMM Epistemic Model", "InterfaceEpi");
	public static LogicTreeLevel<NSHM27_GMMs.Intraslab> INTRASLAB_GMM =
			LogicTreeLevel.forEnum(NSHM27_GMMs.Intraslab.class, "Intraslab GMM", "IntraslabGMM");
	public static LogicTreeLevel<NSHM27_GMM_EpistemicModels.Intraslab> INTRASLAB_GMM_EPISTEMIC =
			LogicTreeLevel.forEnum(NSHM27_GMM_EpistemicModels.Intraslab.class, "Intraslab GMM Epistemic Model", "IntraslabEpi");

	public static List<LogicTreeLevel<? extends LogicTreeNode>> buildGMCLevels() {
		return buildGMCLevels(null);
	}

	public static List<LogicTreeLevel<? extends LogicTreeNode>> buildGMCLevels(TectonicRegionType trt) {
		List<LogicTreeLevel<? extends LogicTreeNode>> levels = new ArrayList<>();
		
		if (trt == null || trt == TectonicRegionType.ACTIVE_SHALLOW || trt == TectonicRegionType.VOLCANIC) {
			levels.add(CRUSTAL_GMM);
			levels.add(CRUSTAL_GMM_EPISTEMIC);
		}
		
		if (trt == null || trt == TectonicRegionType.SUBDUCTION_INTERFACE) {
			levels.add(INTERFACE_GMM);
			levels.add(INTERFACE_GMM_EPISTEMIC);
		}
		
		if (trt == null || trt == TectonicRegionType.SUBDUCTION_SLAB) {
			levels.add(INTRASLAB_GMM);
			levels.add(INTRASLAB_GMM_EPISTEMIC);
		}
		
		return levels;
	}
	
	public static void main(String[] args) throws IOException {
//		buildLogicTree(NSHM27_SeismicityRegions.AMSAM, TectonicRegionType.SUBDUCTION_INTERFACE, 2000, 123456789l,
//				SamplingMethod.PAIRWISE_OPTIMIZED_LATIN_HYPERCUBE);
//		System.exit(0);
//		int numSamples = 1000;
//		int numSamples = 5000;
//		int numSamples = 2 << 11;
		int numSamples = 256;
//		int numSamples = 10000;
//		int numSamples = 100000;
		
//		SamplingMethod samplingMethod = SamplingMethod.MONTE_CARLO;
//		SamplingMethod samplingMethod = SamplingMethod.PAIRWISE_OPTIMIZED_LATIN_HYPERCUBE;
		SamplingMethod samplingMethod = SamplingMethod.OWEN_SCRAMBLED_SOBOL;
		
		System.out.println("Will build "+numSamples+" samples with method="+samplingMethod);
		
		TectonicRegionType[] trts = {TectonicRegionType.SUBDUCTION_INTERFACE, TectonicRegionType.SUBDUCTION_SLAB, TectonicRegionType.ACTIVE_SHALLOW};
		NSHM27_SeismicityRegions[] seisRegs = NSHM27_SeismicityRegions.values();
//		NSHM27_SeismicityRegions[] seisRegs = {NSHM27_SeismicityRegions.GNMI};
//		NSHM27_SeismicityRegions[] seisRegs = {NSHM27_SeismicityRegions.AMSAM};
		for (NSHM27_SeismicityRegions seisReg : seisRegs) {
			List<LogicTree<LogicTreeNode>> trees = new ArrayList<>(3);
			for (TectonicRegionType trt : trts) {
				System.out.println("Building for "+seisReg+", "+trt);
				System.out.println("\tRegular:\t"+buildDefault(seisReg, trt, false));
				System.out.println("\tSampled:\t"+buildDefault(seisReg, trt, true));
				System.out.println("\tBuilding sampled tree");
				LogicTree<LogicTreeNode> tree = buildLogicTree(seisReg, trt, numSamples, true, samplingMethod);
				trees.add(tree);
				File treeFile = new File("/tmp/nshm27_tree_test_"+seisReg.name()+"_"+trt.name()+".json");
				tree.write(treeFile);
				LogicTree<LogicTreeNode> tree2 = LogicTree.read(treeFile);
				tree2.write(new File(treeFile.getParentFile(), treeFile.getName()+".repro"));
				LogicTreeBranch<LogicTreeNode> branch = tree2.getBranch(0);
				System.out.println("\tOrig branch origWeight="+branch.getOrigBranchWeight());
				File branchFile = new File("/tmp/nshm27_tree_test_"+seisReg.name()+"_"+trt.name()+"_branch0.json");
				branch.writeToFile(branchFile);
				LogicTreeBranch<LogicTreeNode> branch2 = LogicTreeBranch.read(branchFile);
				System.out.println("\tLoaded branch origWeight="+branch2.getOrigBranchWeight());
				System.out.println("\tLoaded branch rate="+branch2.requireValue(NSHM27_SeisRateModel.class)
						.getRateRecord(seisReg, trt, branch2));
				branch2.writeToFile(new File(branchFile.getParentFile(), branchFile.getName()+".repro"));
			}
			System.out.println("\tBuilding multi-regime");
//			LogicTree<LogicTreeNode> multiTree = buildMultiRegimeTree(seisReg, trees.get(0), trees.get(1), trees.get(2));
			LogicTree<LogicTreeNode> multiTree = buildMultiRegimeTree(seisReg, numSamples, true, samplingMethod);
			for (LogicTreeLevel<? extends LogicTreeNode> level : multiTree.getLevels()) {
				System.out.println("\tMulti-regime level "+level.getName());
				System.out.println("\t\tAffected: "+level.getAffected());
				System.out.println("\t\tNotAffected: "+level.getNotAffected());
			}
			File treeFile = new File("/tmp/nshm27_tree_test_"+seisReg.name()+"_multi.json");
			multiTree.write(treeFile);
			LogicTree<LogicTreeNode> tree2 = LogicTree.read(treeFile);
			tree2.write(new File(treeFile.getParentFile(), treeFile.getName()+".repro"));
			LogicTree<LogicTreeNode> tree = LogicTree.unrollTRTs(multiTree);
			treeFile = new File("/tmp/nshm27_tree_test_"+seisReg.name()+"_multi_unrolled.json");
			tree.write(treeFile);
			tree2 = LogicTree.read(treeFile);
			tree2.write(new File(treeFile.getParentFile(), treeFile.getName()+".repro"));
			tree = LogicTree.applyBinning(tree);
			treeFile = new File("/tmp/nshm27_tree_test_"+seisReg.name()+"_multi_unrolled_binned.json");
			tree.write(treeFile);
			tree2 = LogicTree.read(treeFile);
			tree2.write(new File(treeFile.getParentFile(), treeFile.getName()+".repro"));
		}
	}

}
