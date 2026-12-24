package org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.gmc;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.opensha.sha.util.TectonicRegionType.ACTIVE_SHALLOW;
import static org.opensha.sha.util.TectonicRegionType.SUBDUCTION_INTERFACE;
import static org.opensha.sha.util.TectonicRegionType.VOLCANIC;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.Test;
import org.opensha.commons.logicTree.LogicTreeBranch;
import org.opensha.commons.logicTree.LogicTreeLevel;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.nshmp.shaded.gmm.NshmpGmmInput;
import org.opensha.nshmp.shaded.gmm.NshmpGroundMotion;
import org.opensha.nshmp.shaded.gmm.NshmpGroundMotions;
import org.opensha.nshmp.shaded.gmm.NshmpImt;
import org.opensha.nshmp.shaded.tree.NshmpLogicTree;
import org.opensha.sha.earthquake.faultSysSolution.util.FaultSysHazardCalcSettings;
import org.opensha.sha.earthquake.rupForecastImpl.prvi25.logicTree.PRVI25_GMM_SlabEpistemicModel;
import org.opensha.sha.imr.AttenRelRef;
import org.opensha.sha.imr.AttenRelSupplier;
import org.opensha.sha.imr.attenRelImpl.nshmp.GroundMotionLogicTreeFilter.StringMatching;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper;
import org.opensha.sha.util.TectonicRegionType;

public class NSHM27_GMM_EpistemicModelsTest {

	@Test
	public void testConfiguredEpistemicTrees() {
		NSHM27_GMMs.validateEpistemicTrees(new double[] { 0d, 1d });
	}

	@Test
	public void testStrictModeRequiresOneLeafPerChoice() {
		NshmpGmmInput input = NshmpGmmInput.builder().withDefaults().build();
		NshmpGroundMotion motion = NSHM27_GMMs.ACTIVE_GMM.instance(NshmpImt.PGA).calc(input).get(0).value();
		var single = NshmpLogicTree.<NshmpGroundMotion>builder("single");
		var split = NshmpLogicTree.<NshmpGroundMotion>builder("split");
		for (var choice : NSHM27_GMM_EpistemicModels.Generic.values()) {
			single.addBranch(choice.matchStr, motion, choice.getNodeWeight());
			split.addBranch(choice.matchStr + " : sigma-a", motion, choice.getNodeWeight() / 2d);
			split.addBranch(choice.matchStr + " : sigma-b", motion, choice.getNodeWeight() / 2d);
		}
		NSHM27_GMM_EpistemicModels.validateTree(single.build(), "single", true);
		var splitTree = split.build();
		NSHM27_GMM_EpistemicModels.validateTree(splitTree, "split", false);
		IllegalStateException error = assertThrows(IllegalStateException.class,
				() -> NSHM27_GMM_EpistemicModels.validateTree(splitTree, "split", true));
		assertTrue(error.getMessage(), error.getMessage().contains("6 leaves, expected exactly 3"));
	}

	@Test
	public void testRejectsNormalizedTreeWithWrongEpistemicWeights() {
		NshmpGmmInput input = NshmpGmmInput.builder().withDefaults().build();
		NshmpGroundMotion motion = NSHM27_GMMs.ACTIVE_GMM.instance(NshmpImt.PGA).calc(input).get(0).value();
		NshmpLogicTree<NshmpGroundMotion> tree = NshmpLogicTree.<NshmpGroundMotion>builder("test")
				.addBranch(NshmpGroundMotions.EPI_LO, motion, 0.2d)
				.addBranch(NshmpGroundMotions.EPI_OFF, motion, 0.6d)
				.addBranch(NshmpGroundMotions.EPI_HI, motion, 0.2d)
				.build();

		IllegalStateException error = assertThrows(IllegalStateException.class,
				() -> NSHM27_GMM_EpistemicModels.validateTree(tree, "test GMM (PGA)", true));
		assertTrue(error.getMessage(), error.getMessage().contains("has weight 0.2, expected 0.185"));
	}

	@Test
	public void testRegionalEpistemicNodesUseAssignedTRT() {
		LogicTreeBranch<?> branch = branch(NSHM27_GMM_EpistemicModels.Crustal.EPI_LOW,
				NSHM27_GMM_EpistemicModels.Interface.EPI_OFF);
		AttenRelSupplier crustal = AttenRelRef.USGS_NSHM27_ACTIVE;
		Map<TectonicRegionType, AttenRelSupplier> upstream = Map.of(
				ACTIVE_SHALLOW, crustal, VOLCANIC, crustal, SUBDUCTION_INTERFACE, crustal);
		Map<TectonicRegionType, AttenRelSupplier> suppliers =
				FaultSysHazardCalcSettings.getGMM_Suppliers(branch, upstream, false);

		NSHMP_GMM_Wrapper volcanicIMR = (NSHMP_GMM_Wrapper) suppliers.get(VOLCANIC).get();
		assertEquals(ACTIVE_SHALLOW, volcanicIMR.getTRT());
		assertFilter(NshmpGroundMotions.EPI_LO, volcanicIMR);
		assertFilter(NshmpGroundMotions.EPI_LO, (NSHMP_GMM_Wrapper) suppliers.get(ACTIVE_SHALLOW).get());
		assertFilter(NshmpGroundMotions.EPI_OFF, (NSHMP_GMM_Wrapper) suppliers.get(SUBDUCTION_INTERFACE).get());
	}

	@Test
	public void testSingleSupplierUsesModelTRT() {
		LogicTreeBranch<?> branch = branch(PRVI25_GMM_SlabEpistemicModel.EPI_HIGH);
		Map<TectonicRegionType, AttenRelSupplier> upstream =
				FaultSysHazardCalcSettings.wrapInTRTMap(AttenRelRef.USGS_NSHM27_SLAB);
		Map<TectonicRegionType, AttenRelSupplier> suppliers =
				FaultSysHazardCalcSettings.getGMM_Suppliers(branch, upstream, false);

		assertFilter(NshmpGroundMotions.EPI_HI, (NSHMP_GMM_Wrapper) suppliers.get(ACTIVE_SHALLOW).get());
	}

	private static LogicTreeBranch<LogicTreeNode> branch(LogicTreeNode... nodes) {
		List<LogicTreeLevel<? extends LogicTreeNode>> levels = new ArrayList<>();
		for (LogicTreeNode node : nodes) {
			Class<?> type = node.getClass();
			levels.add(LogicTreeLevel.forEnumUnchecked(type, type.getSimpleName(), type.getSimpleName()));
		}
		return new LogicTreeBranch<>(levels, List.of(nodes));
	}

	private static void assertFilter(String expected, NSHMP_GMM_Wrapper imr) {
		StringMatching filter = (StringMatching) imr.getGroundMotionTreeFilter();
		assertArrayEquals(new String[] { expected }, filter.getRequired());
	}
}
