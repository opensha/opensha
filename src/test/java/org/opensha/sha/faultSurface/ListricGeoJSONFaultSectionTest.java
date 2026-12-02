package org.opensha.sha.faultSurface;

import static org.junit.Assert.*;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.Collections;
import java.util.List;

import org.junit.Test;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationUtils;
import org.opensha.commons.geo.Region;
import org.opensha.commons.geo.json.Feature;
import org.opensha.commons.geo.json.FeatureProperties;
import org.opensha.commons.geo.json.Geometry;
import org.opensha.sha.earthquake.faultSysSolution.ruptures.util.GeoJSONFaultReader;
import org.opensha.sha.earthquake.faultSysSolution.util.FaultSectionBranchAverager;
import org.opensha.sha.earthquake.faultSysSolution.util.SubSectionBuilder;
import org.opensha.sha.faultSurface.ApproxEvenlyGriddedSurface.TraceSampler;
import org.opensha.sha.simulators.stiffness.SubSectStiffnessCalculator;

public class ListricGeoJSONFaultSectionTest {

	private static Location loc(double east, double north, double depth) {
		Location origin = new Location(34d, -118d, depth);
		return LocationUtils.location(origin, Math.atan2(east, north), Math.hypot(east, north));
	}

	private static FaultTrace trace(Location... locations) {
		FaultTrace trace = new FaultTrace(null);
		Collections.addAll(trace, locations);
		return trace;
	}

	private static List<FaultTrace> fourTraces() {
		return List.of(
				trace(loc(0, 0, 0), loc(0, 12, 0)),
				trace(loc(0, 0, 2), loc(0, 12, 2)),
				trace(loc(3, 0, 2), loc(3, 12, 2)),
				trace(loc(7, 0, 5), loc(7, 12, 5)));
	}

	private static GeoJSONFaultSection section(List<FaultTrace> traces, boolean zone) {
		FeatureProperties props = new FeatureProperties();
		props.set(GeoJSONFaultSection.FAULT_NAME, "Listric Fault");
		props.set(GeoJSONFaultSection.RAKE, 90d);
		Geometry geometry = new Geometry.MultiLineString(traces);
		if (zone) {
			Region region = new Region(new Location(33.9, -118.1), new Location(34.2, -117.8));
			geometry = new Geometry.GeometryCollection(geometry, new Geometry.Polygon(region));
		}
		return GeoJSONFaultSection.fromFeature(new Feature(42, geometry, props));
	}

	private static GeoJSONFaultSection roundTrip(FaultSection section) throws IOException {
		return GeoJSONFaultSection.fromFeature(Feature.fromJSON(GeoJSONFaultSection.toFeature(section).toJSON()));
	}

	@Test
	public void traceStackSurvivesCopiesAndGeoJSONWithAZone() throws IOException {
		List<FaultTrace> traces = fourTraces();
		GeoJSONFaultSection section = section(traces, true);
		assertEquals(traces, section.getFaultTraces());
		assertEquals(section.getFaultTrace(), section.getFaultTraces().get(0));
		assertEquals(section.getLowerFaultTrace(), section.getFaultTraces().get(3));
		assertEquals(0d, section.getOrigAveUpperDepth(), 0d);
		assertEquals(5d, section.getAveLowerDepth(), 0d);
		assertEquals(36.435, section.getAveDip(), 1e-3);

		GeoJSONFaultSection reloaded = roundTrip(section);
		assertNotNull(reloaded.getZonePolygon());
		assertEquals(section.getFaultTraces(), reloaded.getFaultTraces());
		var originalGrid = section.getApproxGriddedSurface(2d, false);
		var reloadedGrid = reloaded.getApproxGriddedSurface(2d, false);
		assertEquals(originalGrid.getEvenlyDiscritizedListOfLocsOnSurface(),
				reloadedGrid.getEvenlyDiscritizedListOfLocsOnSurface());
		assertEquals(section.getFaultTraces(), section.clone().getFaultTraces());
		FaultSectionBranchAverager averager = new FaultSectionBranchAverager(List.of(section));
		averager.addWeighted(List.of(section), 1d);
		assertEquals(section.getFaultTraces(), averager.buildAverageSects().get(0).getFaultTraces());
	}

	@Test
	public void sectionMetricsMeasureCurvedColumnsAndAseismicTrim() {
		GeoJSONFaultSection section = section(fourTraces(), false);
		assertEquals(10d, section.getOrigDownDipWidth(), 1e-5);
		assertEquals(120d, section.getArea(false) * 1e-6, 1e-4);

		section.setAseismicSlipFactor(0.35);
		var firstTrim = section.getApproxGriddedSurface(1d, true);
		assertEquals(6.5, section.getReducedDownDipWidth(), 1e-4);
		assertEquals(2d, section.getReducedAveUpperDepth(), 1e-8);
		assertEquals(78d, section.getArea(true) * 1e-6, 1e-4);
		section.setAseismicSlipFactor(0.65);
		var secondTrim = section.getApproxGriddedSurface(1d, true);
		assertNotSame(firstTrim, secondTrim);
		assertEquals(42d, secondTrim.getArea(), 1e-4);
		assertEquals(secondTrim.getAveWidth(), section.getReducedDownDipWidth(), 1e-10);
		assertEquals(secondTrim.getAveRupTopDepth(), section.getReducedAveUpperDepth(), 1e-10);
	}

	@Test
	public void requiresDepthsForBothTraces() throws IOException {
		String json = """
				{
				  "type": "Feature",
				  "id": 42,
				  "properties": {"FaultName": "Two traces", "Rake": 90},
				  "geometry": {
				    "type": "MultiLineString",
				    "coordinates": [
				      [[-118, 34%s], [-118, 34.1%s]],
				      [[-117.98, 34, 5], [-117.98, 34.1, 5]]
				    ]
				  }
				}
				""";
		Feature complete = Feature.fromJSON(json.formatted(", 0", ", 0"));
		assertEquals(0d, GeoJSONFaultSection.fromFeature(complete).getOrigAveUpperDepth(), 0d);

		Feature missingDepths = Feature.fromJSON(json.formatted("", ""));
		assertThrows(IllegalStateException.class, () -> GeoJSONFaultSection.fromFeature(missingDepths));
	}

	@Test
	public void rejectsMissingDepthsAndInvertedIntermediateTraces() throws IOException {
		Feature feature = Feature.fromJSON("""
				{
				  "type": "Feature",
				  "id": 42,
				  "properties": {"FaultName": "Missing depth", "Rake": 90},
				  "geometry": {
				    "type": "MultiLineString",
				    "coordinates": [
				      [[-118, 34, 0], [-118, 34.1, 0]],
				      [[-117.99, 34, 3], [-117.99, 34.1]],
				      [[-117.98, 34, 5], [-117.98, 34.1, 5]]
				    ]
				  }
				}
				""");
		assertThrows(IllegalStateException.class, () -> GeoJSONFaultSection.fromFeature(feature));

		List<FaultTrace> traces = fourTraces();
		traces.get(2).add(1, loc(3, 6, 1));
		assertThrows(IllegalStateException.class, () -> section(traces, false));
	}

	@Test
	public void subsectionCutsPreserveThreeDimensionalStationsThroughReloadAndStiffness() throws IOException {
		FaultTrace upper = trace(loc(0, 0, 0), loc(0, 12, 0));
		FaultTrace middle = trace(loc(0, 0, 2), loc(0, 5, 4), loc(0, 12, 4));
		FaultTrace lower = trace(loc(6, 0, 8), loc(6, 12, 8));
		GeoJSONFaultSection parent = section(List.of(upper, middle, lower), false);
		// A half-width limit on this surface yields three subsections. Each cut uses a common fraction.
		List<FaultSection> children = SubSectionBuilder.buildSubSects(List.of(parent), 2, 0.5, Double.NaN);
		assertEquals(3, children.size());
		assertTrue(children.stream().anyMatch(child -> child.getFaultTraces().get(1).contains(middle.get(1))));

		StringWriter json = new StringWriter();
		GeoJSONFaultReader.writeFaultSections(json, children);
		List<GeoJSONFaultSection> reloaded = GeoJSONFaultReader.readFaultSections(new StringReader(json.toString()));
		SubSectionBuilder.validateSubSects(reloaded);
		var stiffness = new SubSectStiffnessCalculator(reloaded, 2d, 30000d, 30000d, 0.5);
		for (int i = 0; i < reloaded.size(); i++) {
			FaultSection child = reloaded.get(i);
			assertEquals(42, child.getParentSectionId());
			assertEquals(i, child.getSubSectionIndexAlong());
			assertEquals(children.get(i).getFaultTraces(), child.getFaultTraces());
			for (int j = 0; j < parent.getFaultTraces().size(); j++) {
				FaultTrace parentTrace = parent.getFaultTraces().get(j);
				FaultTrace stations = new TraceSampler(parentTrace, "test").sample(reloaded.size());
				FaultTrace childTrace = child.getFaultTraces().get(j);
				assertEquals(stations.get(i), childTrace.first());
				assertEquals(stations.get(i + 1), childTrace.last());
				if (i > 0)
					assertEquals(reloaded.get(i - 1).getFaultTraces().get(j).last(), childTrace.first());
			}
			assertFalse(stiffness.getPatches(child).isEmpty());
		}
	}
}
