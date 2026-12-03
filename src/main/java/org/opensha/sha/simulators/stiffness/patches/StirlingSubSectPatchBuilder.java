package org.opensha.sha.simulators.stiffness.patches;

import java.util.ArrayList;
import java.util.List;

import com.google.common.base.Preconditions;
import org.apache.commons.math3.geometry.euclidean.threed.Vector3D;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationUtils;
import org.opensha.commons.geo.LocationVector;
import org.opensha.sha.earthquake.FocalMechanism;
import org.opensha.sha.faultSurface.AbstractEvenlyGriddedSurface;
import org.opensha.sha.faultSurface.EvenlyGriddedSurface;
import org.opensha.sha.faultSurface.FaultSection;
import org.opensha.sha.faultSurface.StirlingGriddedSurface;

/** Fits rectangles to Stirling grid cells or places fixed-size squares using the legacy rules. */
public final class StirlingSubSectPatchBuilder implements SubSectPatchBuilder {
	/** Placement policy local to Stirling rectangles. */
	public enum Placement {
		FILL_OVERLAP, CENTERED, FILL
	}

	private final Placement placement;
	private final double gridSpacing;
	private final int utmZone;
	private final char utmChar;

	/** Configure the nominal patch side length in km and the shared Cartesian UTM zone/letter. */
	public StirlingSubSectPatchBuilder(double gridSpacing, int utmZone, char utmChar, Placement placement) {
		this.placement = Preconditions.checkNotNull(placement);
		this.gridSpacing = gridSpacing;
		this.utmZone = utmZone;
		this.utmChar = utmChar;
	}

	@Override
	public List<PatchLocation> buildPatches(FaultSection section, EvenlyGriddedSurface surface) {
		Preconditions.checkState(surface instanceof StirlingGriddedSurface,
				"STIRLING patch generation requires StirlingGriddedSurface; section %s supplies %s. Use TRIANGULAR or AUTO.",
				section.getSectionName(), surface.getClass().getName());
		StirlingGriddedSurface stirling = (StirlingGriddedSurface) surface;
		return switch (placement) {
			case FILL -> buildCellPatches(section, stirling);
			case CENTERED -> buildCenteredPatches(section, stirling);
			case FILL_OVERLAP -> buildFillOverlapPatches(section, stirling);
		};
	}

	private List<PatchLocation> buildCellPatches(FaultSection section, StirlingGriddedSurface surface) {
		GriddedSurfaceGeometry grid = new GriddedSurfaceGeometry(surface, utmZone, utmChar);
		List<PatchLocation> patches = new ArrayList<>((grid.rows - 1) * (grid.cols - 1));
		double rake = section.getAveRake();
		for (int r = 0; r < grid.rows - 1; r++) {
			for (int c = 0; c < grid.cols - 1; c++) {
				Vector3D upperLeft = grid.point(r, c);
				Vector3D upperRight = grid.point(r, c + 1);
				Vector3D lowerLeft = grid.point(r + 1, c);
				Vector3D lowerRight = grid.point(r + 1, c + 1);
				Vector3D center = new Vector3D(0.25, upperLeft, 0.25, upperRight, 0.25, lowerLeft, 0.25, lowerRight);
				// Opposite edges give the along-strike and down-dip tangents at the cell center.
				Vector3D along = upperRight.subtract(upperLeft).add(lowerRight.subtract(lowerLeft)).scalarMultiply(0.5);
				Vector3D down = lowerLeft.subtract(upperLeft).add(lowerRight.subtract(upperRight)).scalarMultiply(0.5);
				Vector3D normal = down.crossProduct(along);
				if (normal.getZ() < 0d)
					normal = normal.negate();
				double horizontalNormal = Math.hypot(normal.getX(), normal.getY());
				double strike = horizontalNormal == 0d
						? Math.atan2(along.getX(), along.getY())
						: Math.atan2(-normal.getY(), normal.getX());
				double dip = Math.atan2(horizontalNormal, normal.getZ());
				// Use the mean along-strike tangent and preserve the two-triangle area for skewed cells.
				double lengthKM = along.getNorm();
				double widthKM = grid.cellArea(r, c) / lengthKM;
				FocalMechanism mechanism = new FocalMechanism((Math.toDegrees(strike) + 360d) % 360d,
						Math.toDegrees(dip), rake);
				RectangularPatch patch = new RectangularPatch(center.scalarMultiply(1000d).toArray(),
						lengthKM * 1000d, widthKM * 1000d, mechanism);
				Location[] corners = new Location[4];
				for (int i = 0; i < corners.length; i++)
					corners[i] = grid.location(new Vector3D(patch.corner[3 - i]).scalarMultiply(0.001));
				patches.add(new PatchLocation(patch, grid.location(center), corners));
			}
		}
		return patches;
	}

	private List<PatchLocation> buildCenteredPatches(FaultSection sect, StirlingGriddedSurface surf) {
		double surfLength = surf.getAveLength();
		double surfWidth = surf.getAveWidth();
		int numAS = Math.max(1, (int) (surfLength / gridSpacing));
		int numDD = Math.max(1, (int) (surfWidth / gridSpacing));
		double outerSpacingAS = surfLength / numAS;
		double outerSpacingDD = surfWidth / numDD;

		double aveDip = surf.getAveDip();
		double aveRake = sect.getAveRake();

		List<PatchLocation> myPatches = new ArrayList<>();

		double dipRad = Math.toRadians(aveDip);

		for (int i = 0; i < numAS; i++) {
			// we want the middle so add 0.5 to index
			double das = outerSpacingAS * (i + 0.5);
			for (int j = 0; j < numDD; j++) {
				double ddw = outerSpacingDD * (j + 0.5);

				PatchLocation patchLoc = buildSquarePatch(surf, aveDip, aveRake, dipRad, das, ddw);
				myPatches.add(patchLoc);
			}
		}
		return myPatches;
	}

	private List<PatchLocation> buildFillOverlapPatches(FaultSection sect, StirlingGriddedSurface surf) {

		double surfLength = surf.getAveLength();
		double surfWidth = surf.getAveWidth();

		List<Double> dasCenters = calcFullOverlapCenters(surfLength, gridSpacing);
		List<Double> dasWidths = calcFullOverlapCenters(surfWidth, gridSpacing);

		double aveDip = surf.getAveDip();
		double aveRake = sect.getAveRake();

		List<PatchLocation> myPatches = new ArrayList<>();

		double dipRad = Math.toRadians(aveDip);

		for (double das : dasCenters) {
			for (double ddw : dasWidths) {
				PatchLocation patchLoc = buildSquarePatch(surf, aveDip, aveRake, dipRad, das, ddw);
				myPatches.add(patchLoc);
			}
		}
		return myPatches;
	}

	private static List<Double> calcFullOverlapCenters(double length, double gridSpacing) {
		List<Double> centers = new ArrayList<>();
		if (length <= gridSpacing) {
			centers.add(0.5 * length);
			return centers;
		}
		double firstCenter = 0.5 * gridSpacing;
		double lastCenter = length - 0.5 * gridSpacing;
		centers.add(firstCenter);
		double residual = length - 2 * gridSpacing;
		if (residual > 0) {

			// we have extra in the middle that we need to fill
			int numMiddles = (int) Math.ceil(residual / gridSpacing);
			if (numMiddles == 1) {
				// just put it in the very middle
				centers.add(length * 0.5);
			} else {
				// more complicated, we need to space it out for equal overlap

				// this is the length between the center of the first and last ones
				double subLength = length - gridSpacing;
				// this is the center-to-center spacing
				double subSpacing = subLength / (2 + numMiddles - 1);
				for (int i = 0; i < numMiddles; i++)
					centers.add(firstCenter + subSpacing * (i + 1));
				double lastMiddleCenter = centers.get(centers.size() - 1);
				double calcLastCenter = lastMiddleCenter + subSpacing;
				Preconditions.checkState((float) calcLastCenter == (float) lastCenter,
						"middle alignment is off for length=%s, spacing=%s.\n\tcalcLast=%s != last=%s"
								+ "\n\tresidual=%s, subLen=%s, numMiddles=%s, subSpacing=%s"
								+ "\n\tcenters excluding end: %s",
						length, gridSpacing, calcLastCenter, lastCenter, residual, subLength, numMiddles,
						subSpacing, centers);
			}
		}

		centers.add(lastCenter);
		return centers;
	}

	private PatchLocation buildSquarePatch(AbstractEvenlyGriddedSurface surf, double aveDip, double aveRake,
			double dipRad, double das, double ddw) {
		Location center = surf.getInterpolatedLocation(das, ddw);
		int col = Math.min(surf.getNumCols() - 1, Math.max(1,
				(int) (das / surf.getGridSpacingAlongStrike())));
		double strike = LocationUtils.azimuth(surf.getLocation(0, col - 1), surf.getLocation(0, col));

		FocalMechanism mech = new FocalMechanism(strike, aveDip, aveRake);
		double lengthM = gridSpacing * 1000d;
		RectangularPatch patch = new RectangularPatch(center, utmZone, utmChar, lengthM, lengthM, mech);
		Location[] corners = new Location[4];
		double halfSpacingKM = 0.5 * gridSpacing;
		LocationVector alongStrikeHalfForward = new LocationVector(strike, halfSpacingKM, 0d);
		LocationVector alongStrikeHalfBackward = new LocationVector(strike, -halfSpacingKM, 0d);
		double halfDipVert = Math.sin(dipRad) * halfSpacingKM;
		double halfDipHorz = Math.cos(dipRad) * halfSpacingKM;
		LocationVector downDipHalf = new LocationVector(strike + 90d, halfDipHorz, halfDipVert);
		LocationVector upDipHalf = new LocationVector(strike - 90d, halfDipHorz, -halfDipVert);
		corners[0] = LocationUtils.location(LocationUtils.location(center, upDipHalf),
				alongStrikeHalfBackward); // upper left
		corners[1] = LocationUtils.location(LocationUtils.location(center, upDipHalf),
				alongStrikeHalfForward); // upper right
		corners[2] = LocationUtils.location(LocationUtils.location(center, downDipHalf),
				alongStrikeHalfForward); // bottom right
		corners[3] = LocationUtils.location(LocationUtils.location(center, downDipHalf),
				alongStrikeHalfBackward); // bottom left
		PatchLocation patchLoc = new PatchLocation(patch, center, corners);
		return patchLoc;
	}

}
