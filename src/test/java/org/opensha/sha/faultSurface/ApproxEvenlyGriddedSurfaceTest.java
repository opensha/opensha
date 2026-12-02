package org.opensha.sha.faultSurface;

import static org.junit.Assert.*;

import java.util.List;

import org.junit.Test;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationUtils;
import org.opensha.sha.simulators.stiffness.patches.TriangularSubSectPatchBuilder;

/** Analytic local Cartesian fixtures; nominal grid spacing is intentionally unrelated to cell area. */
public class ApproxEvenlyGriddedSurfaceTest {
	private static final Location ORIGIN = new Location(0d, 0d);
	private static final double ANGLE_TOL = 2e-4;

	@FunctionalInterface
	private interface Shape { double[] point(double u, double v); }

	private static Location location(double east, double north, double depth) {
		Location horizontal = LocationUtils.location(ORIGIN, Math.atan2(east, north), Math.hypot(east, north));
		return new Location(horizontal.getLatitude(), horizontal.getLongitude(), depth);
	}

	private static FaultTrace trace(double east, double depth, double... north) {
		FaultTrace trace = new FaultTrace(null);
		for (double station : north)
			trace.add(location(east, station, depth));
		return trace;
	}

	private static ApproxEvenlyGriddedSurface sample(int rows, int cols, Shape shape) {
		ApproxEvenlyGriddedSurface surface = new ApproxEvenlyGriddedSurface(rows, cols, 123d);
		for (int r=0; r<rows; r++) for (int c=0; c<cols; c++) {
			double[] p = shape.point((double)c/(cols-1), (double)r/(rows-1));
			surface.setLocation(r, c, location(p[0], p[1], p[2]));
		}
		return surface;
	}

	private static ApproxEvenlyGriddedSurface plane(double dip, double direction, double skew) {
		double delta = Math.toRadians(dip), az = Math.toRadians(direction);
		return sample(4, 6, (u,v) -> {
			double along = 2*u+skew*v, down = 2*v*Math.cos(delta);
			return new double[] {along*(-Math.cos(az))+down*Math.sin(az),
					along*Math.sin(az)+down*Math.cos(az), 3+2*v*Math.sin(delta)};
		});
	}

	private static void directionEquals(double expected, double actual, double tolerance) {
		double diff = Math.abs(expected-actual)%360d;
		assertEquals(0d, Math.min(diff, 360d-diff), tolerance);
	}

	@Test public void planarDipsAndDirectionsIncludingSkew() {
		for (double dip : new double[] {0.01, 30, 60, 89.99, 90})
			for (double az : new double[] {0, 1, 90, 179, 270, 359}) {
				var surface = plane(dip, az, 0.7);
				assertEquals(dip, surface.getAveDip(), ANGLE_TOL);
				directionEquals(az, surface.getAveDipDirection(), 0.002);
				directionEquals((az+270d)%360d, surface.getAveStrike(), 0.002);
			}
	}

	@Test public void verticalCurvedFaultStaysVertical() {
		var surface = sample(4, 17, (u,v) -> new double[] {Math.sin(Math.PI*u), 3*u, 2+v*(1+u)});
		assertEquals(90d, surface.getAveDip(), 1e-9);
		assertTrue(surface.getAveDip() <= 90d);
		assertTrue(Double.isFinite(surface.getAveDipDirection()));
	}

	@Test public void verticalTraceConstructorPreservesOrderingAndInputs() {
		FaultTrace upper = new FaultTrace("upper"), lower = new FaultTrace("lower");
		upper.add(location(0, 0, 2)); upper.add(location(0, 2, 2));
		lower.add(location(0, 0, 4)); lower.add(location(0, 2, 4));
		Location firstUpper = upper.first(), firstLower = lower.first();
		var surface = new ApproxEvenlyGriddedSurface(upper, lower, 0.5);
		assertEquals(upper.first(), surface.getUpperEdge().first());
		assertEquals(firstUpper, upper.first());
		assertEquals(firstLower, lower.first());
		assertEquals(90d, surface.getAveDip(), 1e-9);
		directionEquals(90, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void nearlyVerticalNoiseDoesNotFlipDirections() {
		var surface = sample(5, 8, (u,v) -> new double[] {1e-9*v*Math.sin(8*u), 2*u, 2+v});
		assertEquals(90d, surface.getAveDip(), 1e-6);
		directionEquals(90d, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void horizontalUsesStrikeConventionAtAnyScale() {
		for (double size : new double[] {1e-5, 1, 10}) {
			var surface = sample(3, 4, (u,v) -> new double[] {size*v, size*u, 2});
			assertEquals(0d, surface.getAveDip(), 1e-10);
			directionEquals(90d, surface.getAveDipDirection(), ANGLE_TOL);
		}
	}

	@Test public void opposingDirectionsCancelWithoutCancellingDip() {
		// Two equal-area 45-degree bands dip east and west. Their average
		// normal is vertical, but their mean local dip must remain 45 degrees.
		var surface = new ApproxEvenlyGriddedSurface(3, 2, 1);
		for (int c=0; c<2; c++) {
			surface.setLocation(0, c, location(0, c, 2));
			surface.setLocation(1, c, location(1, c, 3));
			surface.setLocation(2, c, location(0, c, 4));
		}
		assertEquals(45d, surface.getAveDip(), ANGLE_TOL);
		directionEquals(90d, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void directionCancellationUsesEdgeConvention() {
		// Vertical cells with opposite winding have equal and opposite normals.
		// This deliberately backtracking trace exercises an undefined resultant.
		var surface = new ApproxEvenlyGriddedSurface(2, 3, 1);
		for (int r=0; r<2; r++) {
			surface.setLocation(r, 0, location(0, 0, 2+r));
			surface.setLocation(r, 1, location(0, 1, 2+r));
			surface.setLocation(r, 2, location(0, 0, 2+r));
		}
		assertEquals(90d, surface.getAveDip(), 1e-9);
		double expected = (surface.getRowAsTrace(0).getAveStrike()+90d)%360d;
		directionEquals(expected, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void missingGridLocationsFailClearly() {
		var surface = new ApproxEvenlyGriddedSurface(2, 2, 1);
		surface.setLocation(0, 0, location(0, 0, 2));
		assertThrows(IllegalStateException.class, surface::getAveDip);
	}

	@Test public void areaWeightedListricDipUsesAllRows() {
		var surface = new ApproxEvenlyGriddedSurface(3, 2, 99);
		for (int c=0; c<2; c++) {
			surface.setLocation(0, c, location(0, c, 2));
			surface.setLocation(1, c, location(2*Math.cos(Math.PI/6), c, 3));
			surface.setLocation(2, c, location(2*Math.cos(Math.PI/6)+0.5, c, 3+Math.sin(Math.PI/3)));
		}
		assertEquals(40d, surface.getAveDip(), ANGLE_TOL); // (2*30 + 1*60)/3
		directionEquals(90d, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test
	public void threeTracesUseCommonFractionalStations() {
		FaultTrace upper = trace(0, 1, 0, 6);
		FaultTrace middle = trace(0, 3, 7, 5, -1);
		FaultTrace lower = trace(3, 3, -2, 8);
		var surface = new ApproxEvenlyGriddedSurface(List.of(upper, middle, lower), 4d);
		assertEquals(3, surface.getNumRows());
		assertEquals(3, surface.getNumCols());
		assertEquals(middle.last(), surface.getLocation(1, 0));
		assertEquals(middle.first(), surface.getLocation(1, 2));
		assertEquals(location(0, 7, 3), middle.first());
		assertEquals(3d, LocationUtils.horzDistance(upper.first(), surface.getLocation(0, 1)), 1e-8);
		assertEquals(4d, LocationUtils.horzDistance(middle.last(), surface.getLocation(1, 1)), 1e-8);
		assertEquals(0.5 * lower.getTraceLength(),
				LocationUtils.horzDistance(lower.first(), surface.getLocation(2, 1)), 1e-8);
		assertEquals(90d * 14d / 41d, surface.getAveDip(), ANGLE_TOL);
		assertEquals(41d, surface.getArea(), 1e-4);
	}

	@Test
	public void alongStrikeStationsIncludeVerticalTraceLength() {
		FaultTrace upper = trace(0, 1, 0);
		upper.add(location(0, 0, 9));
		upper.add(location(0, 0, 9));
		upper.add(location(0, 6, 9));
		FaultTrace lower = trace(0, 11, 0, 6);
		lower.add(0, location(0, 0, 3));
		var surface = new ApproxEvenlyGriddedSurface(upper, lower, 3.5);
		assertEquals(5, surface.getNumCols());
		assertEquals(upper.first(), surface.getLocation(0, 0));
		assertEquals(location(0, 0, 4.5), surface.getLocation(0, 1));
		assertEquals(location(0, 0, 8), surface.getLocation(0, 2));
		assertEquals(2.5, LocationUtils.horzDistance(upper.first(), surface.getLocation(0, 3)), 1e-8);
		assertEquals(upper.last(), surface.getLocation(0, 4));
		assertEquals(lower.last(), surface.getLocation(1, 4));
	}

	@Test
	public void obliqueBendUsesDifferentRowsAndAllowsAseismicCutAcrossIt() {
		List<FaultTrace> traces = obliqueBend(80, 20);
		FaultTrace middle = traces.get(1);
		var full = new ApproxEvenlyGriddedSurface(traces, 2d);
		assertEquals(5, full.getNumRows());
		int lastCol = full.getNumCols() - 1;
		assertEquals(middle.first(), full.getLocation(1, 0));
		assertEquals(middle.last(), full.getLocation(3, lastCol));
		for (int c = 0; c <= lastCol; c++) {
			double depth = middle.first().depth + (middle.last().depth - middle.first().depth) * c / lastCol;
			// Longitude increases down dip on both sides of this bend.
			double lon = middle.first().lon + (middle.last().lon - middle.first().lon) * c / lastCol;
			boolean foundControl = false;
			for (int r = 1; r < full.getNumRows(); r++) {
				Location start = full.getLocation(r - 1, c);
				Location end = full.getLocation(r, c);
				assertTrue(Math.hypot(LocationUtils.horzDistance(start, end), end.depth - start.depth) < 2.8);
				if (Math.abs(end.lon - lon) < 1e-8 && Math.abs(end.depth - depth) < 1e-8)
					foundControl = true;
			}
			assertTrue("missing bend in column " + c, foundControl);
		}
		assertFalse(new TriangularSubSectPatchBuilder(31, 'N').buildPatches(full, 90d).isEmpty());

		var trimmed = new ApproxEvenlyGriddedSurface(traces, 2d, true, 0.5);
		assertEquals(0.5 * full.getArea(), trimmed.getArea(), 1e-7);
		assertTrue(trimmed.getLocation(0, 0).lon > middle.first().lon);
		assertTrue(trimmed.getLocation(0, lastCol).depth < middle.last().depth);
	}

	@Test
	public void sharpObliqueBendFallsBackToSharedRowsForTriangulation() {
		List<FaultTrace> traces = obliqueBend(90, 0);
		var surface = new ApproxEvenlyGriddedSurface(traces, 2d);
		assertEquals(traces.get(1).first(), surface.getLocation(2, 0));
		assertEquals(traces.get(1).last(), surface.getLocation(2, surface.getNumCols() - 1));
		assertFalse(new TriangularSubSectPatchBuilder(31, 'N').buildPatches(surface, 90d).isEmpty());
	}

	@Test
	public void depthVaryingHairpinRetriesWithOneFewerAlongStrikeInterval() {
		// Crafton Hills subsection 0. The lower trace doubles back and changes depth sharply.
		FaultTrace upper = new FaultTrace("upper");
		upper.add(new Location(34.03819, -117.24844, 0d));
		upper.add(new Location(34.03116, -117.23881, 0d));
		upper.add(new Location(34.027653529755554, -117.22024969794143, 0d));
		FaultTrace lower = new FaultTrace("lower");
		lower.add(new Location(34.01240891422692, -117.23904777162456, 4.362580850020099));
		lower.add(new Location(34.02478061743531, -117.24624645214656, 2.424323974609375));
		lower.add(new Location(33.93619188055543, -117.23177734488532, 18.438730981497415));
		var surface = new ApproxEvenlyGriddedSurface(upper, lower, 2d);
		assertFalse(new TriangularSubSectPatchBuilder(11, 'S').buildPatches(surface, 90d).isEmpty());
	}

	private static List<FaultTrace> obliqueBend(double steepDip, double shallowDip) {
		double steep = Math.toRadians(steepDip);
		double shallow = Math.toRadians(shallowDip);
		FaultTrace upper = trace(0, 1, 0, 12);
		FaultTrace middle = new FaultTrace(null);
		FaultTrace lower = new FaultTrace(null);
		for (int c = 0; c < 2; c++) {
			double north = c * 12d;
			double upperWidth = 2d + c * 4d;
			double lowerWidth = 8d - upperWidth;
			double east = upperWidth * Math.cos(steep);
			double depth = 1d + upperWidth * Math.sin(steep);
			middle.add(location(east, north, depth));
			lower.add(location(east + lowerWidth * Math.cos(shallow), north, depth + lowerWidth * Math.sin(shallow)));
		}
		return List.of(upper, middle, lower);
	}

	@Test
	public void fourTracesRetainBendsAndTrimAcrossBands() {
		FaultTrace upper = trace(0, 1, 0, 6);
		FaultTrace upperMiddle = trace(0, 3, 0, 6);
		FaultTrace lowerMiddle = trace(3, 3, 0, 6);
		FaultTrace lower = trace(7, 6, 0, 6);
		List<FaultTrace> traces = List.of(upper, upperMiddle, lowerMiddle, lower);
		var coarse = new ApproxEvenlyGriddedSurface(traces, 20d);
		assertEquals(4, coarse.getNumRows());
		assertEquals(2, coarse.getNumCols());
		for (int i = 0; i < traces.size(); i++) {
			assertEquals(traces.get(i).first(), coarse.getLocation(i, 0));
			assertEquals(traces.get(i).last(), coarse.getLocation(i, 1));
		}
		assertEquals(10d, coarse.getAveWidth(), 1e-5);
		assertEquals(60d, coarse.getArea(), 1e-4);

		var full = new ApproxEvenlyGriddedSurface(traces, 2d);
		for (double fraction : new double[] {0.35, 0.65, 0.999}) {
			var trimmed = new ApproxEvenlyGriddedSurface(traces, 2d, true, fraction);
			assertEquals(full.getArea() * (1d - fraction), trimmed.getArea(), 1e-7);
			assertTrue(trimmed.getAveWidth() < full.getAveWidth());
			int offset = full.getNumRows() - trimmed.getNumRows();
			for (int r = 1; r < trimmed.getNumRows(); r++)
				for (int c = 0; c < trimmed.getNumCols(); c++)
					assertEquals(full.getLocation(offset + r, c), trimmed.getLocation(r, c));
			if (fraction == 0.35)
				assertEquals(3d, trimmed.getLocation(0, 0).getDepth(), 1e-12);
			else
				assertTrue(trimmed.getLocation(0, 0).getDepth() > 3d);
		}
	}

	@Test
	public void pairedTraceTrimmingUsesAreaOnATaperedFault() {
		FaultTrace upper = trace(0, 1, 0, 4);
		FaultTrace lower = trace(0, 9, 0, 12);
		var full = new ApproxEvenlyGriddedSurface(upper, lower, 20d);
		var trimmed = new ApproxEvenlyGriddedSurface(upper, lower, 20d, true, 0.5);
		assertEquals(64d, full.getArea(), 1e-7);
		assertEquals(32d, trimmed.getArea(), 1e-7);
		assertEquals(1d + 4d * (Math.sqrt(5d) - 1d), trimmed.getLocation(0, 0).depth, 1e-7);
		var fromList = new ApproxEvenlyGriddedSurface(List.of(upper, lower), 20d, true, 0.5);
		assertEquals(trimmed.getLocation(0, 0), fromList.getLocation(0, 0));
	}

	@Test
	public void rejectsInvertedIntermediateTraceAtCoarseSpacing() {
		FaultTrace upper = trace(0, 2, 0, 8);
		FaultTrace middle = trace(1, 3, 0, 8);
		middle.add(1, location(1, 4, 1));
		FaultTrace lower = trace(2, 4, 0, 8);
		assertThrows(IllegalStateException.class,
				() -> new ApproxEvenlyGriddedSurface(List.of(upper, middle, lower), 20d));
	}

	@Test public void unequalAlongStrikeCellsUsePhysicalArea() {
		var surface = new ApproxEvenlyGriddedSurface(2, 3, 1);
		double[] north = {0, 1, 4}, depth = {2, 3, 3};
		for (int c=0; c<3; c++) {
			surface.setLocation(0, c, location(0, north[c], 2));
			surface.setLocation(1, c, location(1, north[c], depth[c]));
		}
		// First cell has center normal (0.5,-0.5,1), area sqrt(1.5).
		// Second is a 45-degree cell with three times the along-strike length.
		double a = Math.sqrt(1.5), b = 3*Math.sqrt(2);
		double expected = (a*Math.toDegrees(Math.atan(Math.sqrt(0.5)))+b*45)/(a+b);
		assertEquals(expected, surface.getAveDip(), ANGLE_TOL);
	}

	@Test public void centerOfWarpedCellHasAnalyticOrientation() {
		var surface = sample(2, 2, (u,v) -> new double[] {v, u, 2+2*u*v});
		assertEquals(Math.toDegrees(Math.atan(Math.sqrt(2))), surface.getAveDip(), ANGLE_TOL);
		directionEquals(45d, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void warpedGridRefinementConvergesToAreaIntegral() {
		double weighted = 0, area = 0;
		for (int i=0; i<400; i++) for (int j=0; j<400; j++) {
			double h = 2*Math.hypot((i+0.5)/400, (j+0.5)/400), a = Math.sqrt(1+h*h);
			weighted += a*Math.toDegrees(Math.atan(h)); area += a;
		}
		double expected = weighted/area, previousError = Double.POSITIVE_INFINITY;
		for (int n : new int[] {4, 8, 16, 32}) {
			var surface = sample(n+1, n+1, (u,v) -> new double[] {v, u, 2+2*u*v});
			double error = Math.abs(surface.getAveDip()-expected);
			assertTrue(error < previousError); previousError = error;
			directionEquals(45d, surface.getAveDipDirection(), ANGLE_TOL);
		}
		assertTrue(previousError < 0.01);
	}

	@Test public void triangularTipAndCollapsedCellsContributeTheirArea() {
		var triangle = sample(3, 4, (u,v) -> new double[] {v, 2*u*v, 2+v});
		assertEquals(45d, triangle.getAveDip(), ANGLE_TOL);
		directionEquals(90d, triangle.getAveDipDirection(), ANGLE_TOL);
		var surface = new ApproxEvenlyGriddedSurface(3, 2, 1);
		for (int c=0; c<2; c++) {
			surface.setLocation(0, c, location(0, c, 2));
			surface.setLocation(1, c, location(0, c, 2));
			surface.setLocation(2, c, location(1, c, 3));
		}
		assertEquals(45d, surface.getAveDip(), ANGLE_TOL);
	}

	@Test public void zeroAreaAndOneRowFailClearly() {
		var collapsed = sample(2, 3, (u,v) -> new double[] {0, u, 2});
		assertThrows(IllegalStateException.class, collapsed::getAveDip);
		assertThrows(IllegalStateException.class, collapsed::getAveDipDirection);
		var line = new ApproxEvenlyGriddedSurface(1, 2, 1);
		line.setLocation(0, 0, location(0, 0, 2)); line.setLocation(0, 1, location(0, 1, 2));
		assertThrows(IllegalStateException.class, line::getAveDip);
	}

	@Test public void tinyTraceSurfaceRetainsBothBoundaries() {
		FaultTrace upper = new FaultTrace("upper"), lower = new FaultTrace("lower");
		upper.add(location(0, 0, 2)); upper.add(location(0, 0.1, 2));
		lower.add(location(0.1, 0, 2.1)); lower.add(location(0.1, 0.1, 2.1));
		var surface = new ApproxEvenlyGriddedSurface(upper, lower, 10);
		assertEquals(2, surface.getNumRows()); assertEquals(2, surface.getNumCols());
		assertEquals(45d, surface.getAveDip(), ANGLE_TOL);
		directionEquals(90d, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void nodeEditsInvalidateBothSummaries() {
		var surface = sample(2, 2, (u,v) -> new double[] {v, u, 2+v});
		assertEquals(45d, surface.getAveDip(), ANGLE_TOL);
		assertEquals(90d, surface.getAveDipDirection(), ANGLE_TOL);
		for (int c=0; c<2; c++) surface.set(1, c, location(1, c, 2));
		assertEquals(0d, surface.getAveDip(), ANGLE_TOL);
		for (int c=0; c<2; c++) surface.setLocation(1, c, location(-1, c, 3));
		assertEquals(45d, surface.getAveDip(), ANGLE_TOL);
		directionEquals(270d, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void endpointDipsDoNotHideInteriorDepth() {
		var surface = sample(2, 5, (u,v) -> new double[] {v, 2*u, 2+v*Math.sin(Math.PI*u)});
		assertTrue(surface.getAveDip() > 20);
		assertTrue(surface.getAveDip() < 60);
	}

	@Test public void horizontalCollapsedUpperEdgeUsesLowerStrike() {
		var surface = sample(2, 3, (u,v) -> new double[] {v, u*v, 2});
		assertEquals(0d, surface.getAveDip(), ANGLE_TOL);
		directionEquals(90d, surface.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void columnReversalPreservesNonverticalPlaneDirection() {
		var source = plane(35, 280, 0.3);
		var reversed = new ApproxEvenlyGriddedSurface(source.getNumRows(), source.getNumCols(), 1);
		for (int r=0; r<source.getNumRows(); r++) for (int c=0; c<source.getNumCols(); c++)
			reversed.setLocation(r, c, source.getLocation(r, source.getNumCols()-1-c));
		assertEquals(source.getAveDip(), reversed.getAveDip(), ANGLE_TOL);
		directionEquals(source.getAveDipDirection(), reversed.getAveDipDirection(), ANGLE_TOL);
	}

	@Test public void directionGetterAlsoInitializesDip() {
		var surface = plane(30, 135, 0);
		directionEquals(135, surface.getAveDipDirection(), ANGLE_TOL);
		assertEquals(30, surface.getAveDip(), ANGLE_TOL);
	}

	@Test public void invalidGridSpacingFailsEarly() {
		for (double spacing : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY})
			assertThrows(IllegalArgumentException.class, () -> new ApproxEvenlyGriddedSurface(2, 2, spacing));
	}

	@Test public void directionsAcrossNorthUseVectorAverage() {
		var surface = new ApproxEvenlyGriddedSurface(2, 3, 1);
		for (int r=0; r<2; r++) for (int c=0; c<3; c++)
			surface.setLocation(r, c, location(-c, r, 2+r+(c == 1 ? 0.1 : 0)));
		directionEquals(0d, surface.getAveDipDirection(), ANGLE_TOL);
		assertEquals(Math.toDegrees(Math.atan(Math.sqrt(1.01))), surface.getAveDip(), ANGLE_TOL);
	}

	@Test public void aseismicReductionStillRetainsTinySurface() {
		FaultTrace upper = new FaultTrace("upper"), lower = new FaultTrace("lower");
		upper.add(location(0, 0, 2)); upper.add(location(0, 0.1, 2));
		lower.add(location(0.1, 0, 2.1)); lower.add(location(0.1, 0.1, 2.1));
		var surface = new ApproxEvenlyGriddedSurface(upper, lower, 10, true, 0.5);
		assertEquals(2, surface.getNumRows()); assertEquals(2, surface.getNumCols());
		assertEquals(2.05, surface.getLocation(0, 0).getDepth(), 1e-10);
		assertEquals(2.1, surface.getLocation(1, 0).getDepth(), 1e-10);
		assertEquals(45d, surface.getAveDip(), ANGLE_TOL);
	}

	@Test public void strikeUsesInteriorGeometryAndSharesFallback() {
		// Upper edge points north, but along-strike depth variation tilts the
		// plane so its geometric strike is substantially different from north.
		var tilted = sample(3, 4, (u,v) -> new double[] {v, u, 2+u+v});
		directionEquals(315d, tilted.getAveStrike(), ANGLE_TOL);
		directionEquals(tilted.getAveStrike()+90d, tilted.getAveDipDirection(), ANGLE_TOL);
		var horizontal = sample(2, 2, (u,v) -> new double[] {v, u, 2});
		directionEquals(horizontal.getRowAsTrace(0).getAveStrike(), horizontal.getAveStrike(), ANGLE_TOL);
	}

	@Test public void cachedStrikeChangesWhenNodesChange() {
		var surface = sample(2, 2, (u,v) -> new double[] {v, u, 2+v});
		directionEquals(0d, surface.getAveStrike(), ANGLE_TOL);
		for (int r=0; r<2; r++) surface.setLocation(r, 1, location(r, 1, 3+r));
		directionEquals(315d, surface.getAveStrike(), ANGLE_TOL);
	}

	@Test public void geographicWrapAndHighLatitudeRemainFinite() {
		for (Location origin : new Location[] {new Location(0, 179.999), new Location(80, -120)}) {
			var surface = new ApproxEvenlyGriddedSurface(2, 2, 1);
			for (int r=0; r<2; r++) for (int c=0; c<2; c++) {
				Location p = LocationUtils.location(origin, Math.atan2(r, c), Math.hypot(r, c));
				surface.setLocation(r, c, new Location(p.getLatitude(), p.getLongitude(), 2+r));
			}
			assertEquals(45d, surface.getAveDip(), 0.1);
			directionEquals(90d, surface.getAveDipDirection(), 0.1);
		}
	}
}
