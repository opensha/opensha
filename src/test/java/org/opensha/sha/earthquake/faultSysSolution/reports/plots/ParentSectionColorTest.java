package org.opensha.sha.earthquake.faultSysSolution.reports.plots;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.Test;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationUtils;
import org.opensha.commons.geo.LocationVector;
import org.opensha.refFaultParamDb.vo.FaultSectionPrefData;
import org.opensha.sha.earthquake.faultSysSolution.ruptures.util.SectionDistanceAzimuthCalculator;
import org.opensha.sha.faultSurface.FaultSection;
import org.opensha.sha.faultSurface.FaultTrace;

public class ParentSectionColorTest {
	private static FaultSection section(int id, int parent, double eastKm) {
		var section = new FaultSectionPrefData();
		section.setSectionId(id);
		section.setParentSectionId(parent);
		section.setSectionName("Section " + id);
		Location start = LocationUtils.location(new Location(34, -118, 1), new LocationVector(90, eastKm, 0));
		FaultTrace trace = new FaultTrace(section.getSectionName());
		trace.add(start);
		trace.add(LocationUtils.location(start, new LocationVector(0, 1, 0)));
		section.setFaultTrace(trace);
		return section;
	}

	private static final class Distances extends SectionDistanceAzimuthCalculator {
		private final Map<String, Double> supplied = new HashMap<>();
		final List<String> reads = Collections.synchronizedList(new ArrayList<>());

		Distances(List<? extends FaultSection> sections) {
			super(sections);
		}

		private static String key(int a, int b) {
			return Math.min(a, b) + ":" + Math.max(a, b);
		}

		void supply(int a, int b, double value) {
			supplied.put(key(a, b), value);
		}

		@Override
		public double getDistance(int a, int b) {
			String key = key(a, b);
			reads.add(key);
			if (isDistanceCached(a, b))
				return super.getDistance(a, b);
			Double value = supplied.get(key);
			assertNotNull("Unexpected uncached distance calculation: " + key, value);
			setDistance(a, b, value);
			return value;
		}
	}

	@Test
	public void uncachedFarPairsAreSkippedButCachedDistancesAreUsed() {
		FaultSection a = section(10, 1, 0), b = section(80, 2, 120);
		var calculator = new Distances(List.of(a, b));
		List<List<FaultSection>> parents = List.of(List.of(a), List.of(b));
		var distances = SectBySectDetailPlots.calcParentColorDistances(parents, calculator);
		assertEquals(Double.POSITIVE_INFINITY, distances[0][1], 0);
		assertTrue(calculator.reads.isEmpty());
		calculator.setDistance(10, 80, 2);
		distances = SectBySectDetailPlots.calcParentColorDistances(parents, calculator);
		assertEquals(2, distances[0][1], 0);
		assertEquals(2, distances[1][0], 0);
		assertEquals(List.of("10:80"), calculator.reads);
	}

	@Test
	public void closestSubsectionPairDefinesOneParentDistance() {
		FaultSection a = section(0, 1, 0), b = section(1, 1, 100);
		FaultSection c = section(2, 2, 101), d = section(3, 2, 102);
		var calculator = new Distances(List.of(a, b, c, d));
		calculator.supply(1, 2, 7);
		calculator.supply(1, 3, 3);
		List<List<FaultSection>> parents = List.of(List.of(a, b), List.of(c, d));
		var distances = SectBySectDetailPlots.calcParentColorDistances(parents, calculator);
		assertEquals(2, distances.length);
		assertEquals(3, distances[0][1], 0);
		assertEquals(2, calculator.reads.size());
		assertTrue(calculator.reads.containsAll(List.of("1:2", "1:3")));
		assertFalse(calculator.isDistanceCached(0, 2));
	}

	@Test
	public void distanceWeightsRemainPositiveAtTwentyKmAndColorPenaltyStopsAtThreshold() {
		assertEquals(.5, SectBySectDetailPlots.parentColorDistanceWeight(7.5), 1e-15);
		double atTwenty = SectBySectDetailPlots.parentColorDistanceWeight(20);
		assertTrue(atTwenty > 0 && atTwenty < .01);
		assertTrue(SectBySectDetailPlots.parentColorDistanceWeight(50) < 1e-12);
		assertEquals(0, SectBySectDetailPlots.parentColorDistanceWeight(Double.POSITIVE_INFINITY), 0);
		assertEquals(1, SectBySectDetailPlots.parentColorValuePenalty(0), 0);
		assertEquals(.25, SectBySectDetailPlots.parentColorValuePenalty(.1), 1e-15);
		assertEquals(0, SectBySectDetailPlots.parentColorValuePenalty(.2), 0);
		assertEquals(0, SectBySectDetailPlots.parentColorValuePenalty(-.8), 0);
	}

	@Test
	public void optimizerSeparatesCloseConflictsAndPreservesPaletteDeterministically() {
		double far = Double.POSITIVE_INFINITY;
		double[][] distances = { { 0, 1, far }, { 1, 0, far }, { far, far, 0 } };
		float[] values = { 0, .01f, .8f };
		var first = SectBySectDetailPlots.improveParentColorAssignment(distances, values, new Random(1));
		var second = SectBySectDetailPlots.improveParentColorAssignment(distances, values, new Random(1));
		assertArrayEquals(first, second);
		assertTrue(Math.abs(values[first[0]] - values[first[1]]) >= .2);
		java.util.Arrays.sort(first);
		assertArrayEquals(new int[] { 0, 1, 2 }, first);
		assertArrayEquals(new float[] { 0, .01f, .8f }, values, 0);
	}

	@Test
	public void adequateColorGapsDoNotTriggerFurtherOptimization() {
		double[][] distances = new double[5][5];
		float[] values = { 0, .25f, .5f, .75f, 1 };
		assertArrayEquals(new int[] { 0, 1, 2, 3, 4 },
				SectBySectDetailPlots.improveParentColorAssignment(distances, values, new Random(1)));
	}

	@Test
	public void colorsFollowInputOrderAndKeepParentsTogetherWithNoncontiguousIds() throws Exception {
		FaultSection a = section(2, 7, 0), b = section(10, 7, 1), full = section(99, -1, 2);
		var calculator = new Distances(List.of(a, b, full));
		calculator.supply(2, 99, 3);
		calculator.supply(10, 99, 3);
		var colors = SectBySectDetailPlots.buildParentSectionColors(List.of(a, b, full), calculator);
		var reversed = SectBySectDetailPlots.buildParentSectionColors(List.of(full, b, a), calculator);
		assertEquals(colors.get(0), colors.get(1));
		assertNotEquals(colors.get(0), colors.get(2));
		assertEquals(colors.get(0), reversed.get(2));
		assertEquals(colors.get(1), reversed.get(1));
		assertEquals(colors.get(2), reversed.get(0));
		assertFalse(calculator.isDistanceCached(2, 10));
	}
}
