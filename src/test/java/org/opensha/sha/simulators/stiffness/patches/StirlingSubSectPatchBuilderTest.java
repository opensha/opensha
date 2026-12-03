package org.opensha.sha.simulators.stiffness.patches;

import static org.junit.Assert.*;

import java.util.List;

import org.junit.Test;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationUtils;
import org.opensha.refFaultParamDb.vo.FaultSectionPrefData;
import org.opensha.sha.faultSurface.FaultTrace;
import org.opensha.sha.faultSurface.StirlingGriddedSurface;
import org.opensha.sha.simulators.stiffness.AggregatedStiffnessCalculator;
import org.opensha.sha.simulators.stiffness.AggregatedStiffnessCalculator.AggregationMethod;
import org.opensha.sha.simulators.stiffness.SubSectStiffnessCalculator;
import org.opensha.sha.simulators.stiffness.SubSectStiffnessCalculator.PatchGenerationStrategy;
import org.opensha.sha.simulators.stiffness.SubSectStiffnessCalculator.StiffnessType;

public class StirlingSubSectPatchBuilderTest {
	static FaultSectionPrefData section(int id, double length) {
		FaultSectionPrefData section = new FaultSectionPrefData();
		section.setSectionId(id);
		section.setSectionName("Stirling fixture " + id);
		FaultTrace trace = new FaultTrace("upper");
		trace.add(SurfaceTestFixtures.location(0, 0, 5));
		trace.add(SurfaceTestFixtures.location(0, length, 5));
		section.setFaultTrace(trace);
		section.setAveDip(45);
		section.setAveUpperDepth(5);
		section.setAveLowerDepth(5 + 5 * Math.sin(Math.PI / 4));
		section.setAveRake(90);
		return section;
	}

	static SubSectStiffnessCalculator calculator(FaultSectionPrefData section, PatchGenerationStrategy strategy) {
		return new SubSectStiffnessCalculator(List.of(section), 2, 30000, 30000, .5, strategy, 1);
	}

	@Test
	public void preservesLegacyPlacementForBothStrategies() {
		var section = section(0, 7);
		var surface = (StirlingGriddedSurface) section.getFaultSurface(.2, false, false);
		double length = surface.getAveLength(), width = surface.getAveWidth();
		for (PatchGenerationStrategy strategy : new PatchGenerationStrategy[] {
				PatchGenerationStrategy.STIRLING_FILL_OVERLAP, PatchGenerationStrategy.STIRLING_CENTERED }) {
			var patches = calculator(section, strategy).buildPatches(section);
			double[] along = strategy == PatchGenerationStrategy.STIRLING_CENTERED
					? new double[] { length / 6, length / 2, 5 * length / 6 }
					: new double[] { 1, 1 + (length - 2) / 3, 1 + 2 * (length - 2) / 3, length - 1 };
			double[] down = strategy == PatchGenerationStrategy.STIRLING_CENTERED
					? new double[] { width / 4, 3 * width / 4 }
					: new double[] { 1, width / 2, width - 1 };
			assertEquals(along.length * down.length, patches.size());
			int index = 0;
			for (double x : along) {
				for (double y : down) {
					Location expected = surface.getInterpolatedLocation(x, y);
					var patch = patches.get(index++);
					assertEquals(0, LocationUtils.linearDistanceFast(expected, patch.center), 1e-7);
					assertTrue(patch.patch instanceof RectangularPatch);
					assertEquals(4e6, patch.patch.area, 0);
				}
			}
		}
	}

	@Test
	public void firstColumnStrikeIsDefinedForShortSections() {
		var section = section(0, .1);
		for (PatchGenerationStrategy strategy : new PatchGenerationStrategy[] {
				PatchGenerationStrategy.STIRLING_FILL_OVERLAP, PatchGenerationStrategy.STIRLING_CENTERED }) {
			var patches = calculator(section, strategy).buildPatches(section);
			assertFalse(patches.isEmpty());
			for (var patch : patches)
				assertTrue(Double.isFinite(patch.patch.strike));
		}
	}

	@Test
	public void fillUsesSameCellsAsTriangles() {
		checkGridCells(6.8, 5.4, 45, 90, 4, 3);
		checkGridCells(6.8, 5.4, 45, 55, 4, 3);
		checkGridCells(0.8, 1.3, 90, 90, 1, 1);
	}

	private static void checkGridCells(double length, double width, double dip, float dipDirection,
			int columns, int rows) {
		var section = section(0, length);
		double dipRadians = Math.toRadians(dip);
		section.setAveDip(dip);
		section.setDipDirection(dipDirection);
		section.setAveLowerDepth(section.getOrigAveUpperDepth() + width * Math.sin(dipRadians));
		var surface = section.getFaultSurface(2d, false, false);
		assertEquals(columns + 1, surface.getNumCols());
		assertEquals(rows + 1, surface.getNumRows());
		var rectangularCalc = calculator(section, PatchGenerationStrategy.STIRLING_FILL);
		assertTrue(rectangularCalc.isAreaWeighted());
		var rectangles = rectangularCalc.buildPatches(section);
		var triangles = calculator(section, PatchGenerationStrategy.TRIANGULAR).buildPatches(section);
		assertEquals(columns * rows, rectangles.size());
		assertEquals(2 * rectangles.size(), triangles.size());

		// The true dip is measured perpendicular to strike, even when the grid columns run obliquely.
		double expectedDip = Math.atan2(Math.sin(dipRadians), Math.cos(dipRadians)
				* Math.sin(Math.toRadians(dipDirection)));
		for (int r = 0; r < rows; r++) {
			for (int c = 0; c < columns; c++) {
				int index = r * columns + c;
				RectangularPatch patch = (RectangularPatch) rectangles.get(index).patch;
				double cellArea = triangles.get(2 * index).patch.area + triangles.get(2 * index + 1).patch.area;
				assertEquals(cellArea, patch.area, cellArea * 1e-12);
				assertNotEquals(patch.L, patch.W, 1e-7);
				assertEquals(expectedDip, patch.dip, 0.001);

				double[] expectedCenter = new double[3];
				for (int row = r; row <= r + 1; row++) {
					for (int col = c; col <= c + 1; col++) {
						double[] node = StiffnessPatch.cartesian(surface.getLocation(row, col),
								rectangularCalc.getUTMZone(), rectangularCalc.getUTMLetter());
						for (int i = 0; i < node.length; i++)
							expectedCenter[i] += 0.25 * node[i];
					}
				}
				assertArrayEquals(expectedCenter, patch.center, 1e-8);
			}
		}
	}

	@Test
	public void singlePatchSectionAddsNoSelfInteractions() {
		var source = section(0, 0.8);
		var receiver = section(1, 0.8);
		source.setAveLowerDepth(6);
		receiver.setAveLowerDepth(6);
		FaultTrace offset = new FaultTrace("receiver");
		offset.add(SurfaceTestFixtures.location(5, 0, 5));
		offset.add(SurfaceTestFixtures.location(5, 0.8, 5));
		receiver.setFaultTrace(offset);
		var sections = List.of(source, receiver);
		var calc = new SubSectStiffnessCalculator(sections, 2, 30000, 30000, 0.5,
				PatchGenerationStrategy.STIRLING_CENTERED, 1);
		assertEquals(1, calc.getPatches(source).size());
		assertEquals(1, calc.getPatches(receiver).size());

		var filter = AggregatedStiffnessCalculator.builder(StiffnessType.CFF, calc)
				.allowSectToSelf(true).process(AggregationMethod.FLATTEN).process(AggregationMethod.NUM_POSITIVE)
				.process(AggregationMethod.SUM).process(AggregationMethod.NORM_BY_COUNT).get();
		double crossInteractions = filter.calc(source, receiver) + filter.calc(receiver, source);
		assertEquals(crossInteractions / 2, filter.calc(sections, sections), 0);
		var cache = calc.getAggregationCache(StiffnessType.CFF);
		for (var section : sections) {
			var self = cache.getSectAggregated(null, section, section);
			assertEquals(0, self.get(AggregationMethod.COUNT), 0);
			assertEquals(0, self.get(AggregationMethod.NUM_POSITIVE), 0);
			assertTrue(Double.isNaN(self.get(AggregationMethod.MEDIAN)));
		}
	}

	@Test
	public void separateStrategiesHaveSeparatePatchesAndCaches() {
		var section = section(0, 7);
		var center = calculator(section, PatchGenerationStrategy.STIRLING_CENTERED);
		var fill = calculator(section, PatchGenerationStrategy.STIRLING_FILL_OVERLAP);
		assertEquals(6, center.getPatches(section).size());
		assertEquals(12, fill.getPatches(section).size());
		var centerCache = center.getAggregationCache(StiffnessType.CFF);
		var fillCache = fill.getAggregationCache(StiffnessType.CFF);
		assertNotEquals(centerCache.getCacheFileName(), fillCache.getCacheFileName());
		assertThrows(IllegalStateException.class, () -> fillCache.copyCacheFrom(centerCache));
	}
}
