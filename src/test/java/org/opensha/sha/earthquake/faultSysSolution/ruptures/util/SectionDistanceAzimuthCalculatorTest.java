package org.opensha.sha.earthquake.faultSysSolution.ruptures.util;

import static org.junit.Assert.*;

import java.nio.file.Files;
import java.util.List;

import org.junit.Test;
import org.opensha.commons.geo.Location;
import org.opensha.refFaultParamDb.vo.FaultSectionPrefData;
import org.opensha.sha.faultSurface.FaultTrace;

public class SectionDistanceAzimuthCalculatorTest {
	private static FaultSectionPrefData section(int id, double longitude) {
		var section = new FaultSectionPrefData();
		section.setSectionId(id);
		section.setSectionName("Section " + id);
		FaultTrace trace = new FaultTrace(section.getSectionName());
		trace.add(new Location(34, longitude, 1));
		trace.add(new Location(34.05, longitude, 1));
		section.setFaultTrace(trace);
		section.setAveDip(90);
		section.setAveUpperDepth(1);
		section.setAveLowerDepth(4);
		return section;
	}

	@Test
	public void sparseAndUnsortedIdsPreserveSymmetricDistanceAndDirectedAzimuthCaches() {
		var calculator = new SectionDistanceAzimuthCalculator(List.of(section(37, -118), section(5, -117.9)));
		calculator.setDistance(5, 37, 4);
		assertTrue(calculator.isDistanceCached(37, 5));
		assertEquals(4, calculator.getDistance(37, 5), 0);
		assertEquals(4, calculator.getDistance(5, 37), 0);
		assertEquals(1, calculator.getNumCachedDistances());
		calculator.setAzimuth(37, 5, 90);
		assertTrue(calculator.isAzimuthCached(37, 5));
		assertFalse(calculator.isAzimuthCached(5, 37));
		assertEquals(90, calculator.getAzimuth(37, 5), 0);
		assertEquals(0, calculator.getDistance(37, 37), 0);
		assertTrue(Double.isNaN(calculator.getAzimuth(37, 37)));
	}

	@Test
	public void calculatedGeometryMatchesIndexedIds() {
		var sparse = new SectionDistanceAzimuthCalculator(List.of(section(37, -118), section(5, -117.9)));
		var indexed = new SectionDistanceAzimuthCalculator(List.of(section(0, -118), section(1, -117.9)));
		assertEquals(indexed.getDistance(0, 1), sparse.getDistance(37, 5), 0);
		assertEquals(indexed.getAzimuth(0, 1), sparse.getAzimuth(37, 5), 0);
		assertEquals(indexed.getAzimuth(1, 0), sparse.getAzimuth(5, 37), 0);
		assertSame(sparse.getSurface(37), sparse.getSurface(sparse.getSubSections().get(0)));
	}

	@Test
	public void csvAndArchivableCopiesKeepOriginalIds() throws Exception {
		var sections = List.of(section(37, -118), section(5, -117.9));
		var source = new SectionDistanceAzimuthCalculator(sections);
		source.setDistance(5, 37, 4);
		source.setAzimuth(37, 5, 90);
		var file = Files.createTempFile("sparse-distance-cache-", ".csv");
		try {
			source.writeCacheFile(file.toFile());
			assertTrue(Files.readString(file).contains("37,5,4.0,90.0"));
			var loaded = new SectionDistanceAzimuthCalculator(sections);
			loaded.loadCacheFile(file.toFile());
			assertEquals(4, loaded.getDistance(37, 5), 0);
			assertEquals(90, loaded.getAzimuth(37, 5), 0);
			var archived = SectionDistanceAzimuthCalculator.archivableInstance(source);
			assertEquals(4, archived.getDistance(5, 37), 0);
			assertEquals(90, archived.getAzimuth(37, 5), 0);
			var reordered = new SectionDistanceAzimuthCalculator(List.of(sections.get(1), sections.get(0)));
			assertThrows(IllegalStateException.class, () -> reordered.copyCacheFrom(source));
		} finally {
			Files.delete(file);
		}
	}

	@Test
	public void rejectsDuplicateAndUnknownIds() {
		assertThrows(IllegalArgumentException.class,
				() -> new SectionDistanceAzimuthCalculator(List.of(section(7, -118), section(7, -117.9))));
		var calculator = new SectionDistanceAzimuthCalculator(List.of(section(37, -118), section(5, -117.9)));
		assertThrows(IllegalArgumentException.class, () -> calculator.getDistance(37, 99));
		assertThrows(IllegalArgumentException.class, () -> calculator.getSurface(99));
	}
}
