package org.opensha.sha.faultSurface;

import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

import org.apache.commons.math3.geometry.euclidean.threed.Vector3D;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationList;
import org.opensha.commons.geo.LocationUtils;
import org.opensha.commons.geo.LocationVector;
import org.opensha.sha.faultSurface.utils.GriddedSurfaceUtils;

import com.google.common.base.Preconditions;

/**
 * A fault surface represented by a rectangular grid of geographic locations. The grid can be populated directly
 * or built from an upper trace, a lower trace, and optional intermediate traces that define changes in dip.
 * The requested spacing is a target. Actual spacing can vary along strike and down dip.
 *
 * <p><strong>Trace order and gridding.</strong> Supply the traces from shallowest to deepest, each running in
 * the same along-strike direction with corresponding start and end points. The trace list and the vertex order
 * of each trace are used as supplied. The first points form the first column, even on a left-dipping surface.
 * At corresponding positions, each successive trace must be at least as deep as the one above it.
 *
 * <p>The mean trace length and target spacing set the number of columns. Each trace is sampled at the same
 * fractions of its own three-dimensional length, which includes both horizontal distance and changes in depth.
 * Each column connects the resulting points from upper to lower. The mean three-dimensional column length and
 * target spacing set a single row count for the surface, with at least one interval between each pair of adjacent
 * traces. Each column allocates intervals according to the three-dimensional lengths between its trace points
 * and interpolates evenly within each span. Every sampled trace point is retained in the untrimmed grid.
 * An intermediate trace can fall on different rows in neighboring columns, so a cell can span a change in dip.
 * If that shift folds a cell, all columns use the same interval counts between traces, based on their average
 * separations. For depth-varying traces, the builder can also try one fewer along-strike interval to avoid a fold.
 *
 * <p><strong>Aseismic area reduction.</strong> When enabled, the surface is first gridded at full size. The
 * requested fraction of its area is then cut from the shallow edge. The new top row can be interpolated between
 * two existing rows to reach the target area, and the deeper rows stay in place. The cut can cross an
 * intermediate trace where that trace occupies different rows along strike.
 *
 * <p><strong>Geometry measurements.</strong>
 * <ul>
 * <li>{@link #getArea()} sums the areas of two three-dimensional triangles per cell in a local Cartesian
 *     frame. The triangles share the diagonal from the upper-left to the lower-right corner.</li>
 * <li>{@link #getAveWidth()} averages the three-dimensional path lengths down the grid columns.
 *     {@link #getAveHorizontalWidth()} projects that width using the average dip.
 *     {@link #getAveLength()} uses the number of along-strike intervals times the nominal spacing.
 *     The {@link #computeAveGridSpacingAlongStrike()} and {@link #computeAveGridSpacingDownDip()} methods
 *     measure the actual mean spacing between adjacent grid nodes.</li>
 * <li>{@link #getAveDip()} averages the local dips at cell centers, weighted by the area estimated from each
 *     cell's center tangent plane. {@link #getAveStrike()} and {@link #getAveDipDirection()} use the same
 *     cell orientations. The horizontal components of the area-weighted upward normals give the mean dip direction,
 *     with strike 90 degrees counterclockwise from it. For vertical cells the grid order determines the side.
 *     If the horizontal components vanish or cancel, the strike follows the top grid row, or the bottom row
 *     if the top row has zero horizontal length.</li>
 * <li>{@link #getAveRupTopDepth()} and {@link #getAveRupBottomDepth()} average the node depths in the first
 *     and last rows. The signed distance {@link #getDistanceX(Location) Rx} follows the direction of the
 *     discretized top edge, including where the physical dip points left of that edge.</li>
 * </ul>
 *
 * @author Ned Field (originally), Kevin Milner
 */
public class ApproxEvenlyGriddedSurface extends AbstractEvenlyGriddedSurfaceWithSubsets {

	/**
	 * 
	 */
	private static final long serialVersionUID = 1L;
	
	private FaultTrace upperFaultTrace = null;
	
	// lazily initialized on the first orientation request
	private double avgDip = Double.NaN;
	// lazily initialized on the first orientation request 
	private double avgStrike = Double.NaN;
	// lazily initialized on first call to getAvgRupTopDepth()
	private double aveUpperDepth = Double.NaN;
	// lazily initialized on first call to getAvgRupBottomDepth()
	private double aveLowerDepth = Double.NaN;
	private transient Double aveWidth;
	private transient Double area;
	// Ten micrometers in km: tolerate interpolation roundoff, not inverted boundaries.
	static final double TRACE_DEPTH_TOLERANCE = 1e-8;


	/**
	 * Creates an empty grid. Populate all locations before requesting geometry measurements.
	 *
	 * @param numRows number of rows down dip
	 * @param numCols number of columns along strike
	 * @param aveGridSpacing positive, finite nominal spacing in km, recorded for both directions
	 */
	public ApproxEvenlyGriddedSurface(int numRows,int numCols, double aveGridSpacing) {
		Preconditions.checkArgument(Double.isFinite(aveGridSpacing) && aveGridSpacing > 0d,
				"Grid spacing must be positive and finite");
		setNumRowsAndNumCols(numRows, numCols);
		gridSpacingAlong = aveGridSpacing;
		gridSpacingDown = aveGridSpacing;
		sameGridSpacing = true;
	}


	/**
	 * Builds a surface from two traces, with area reduction disabled and the aseismic slip factor set to zero.
	 *
	 * @param upperFaultTrace trace defining the shallow edge
	 * @param lowerFaultTrace trace defining the deep edge, in the same along-strike direction as the upper trace
	 * @param aveGridSpacing positive, finite target spacing in km
	 */
	public ApproxEvenlyGriddedSurface(FaultTrace upperFaultTrace, FaultTrace lowerFaultTrace, double aveGridSpacing) {
		this(upperFaultTrace, lowerFaultTrace, aveGridSpacing, false, 0d);
	}

	/**
	 * Builds a surface by passing the upper and lower traces, in that order, to
	 * {@link #ApproxEvenlyGriddedSurface(List, double, boolean, double)}.
	 *
	 * @param upperFaultTrace trace defining the shallow edge
	 * @param lowerFaultTrace trace defining the deep edge, in the same along-strike direction as the upper trace
	 * @param aveGridSpacing positive, finite target spacing in km
	 * @param aseisReducesArea whether to apply the aseismic slip factor as an area reduction
	 * @param aseismicSlipFactor fraction of the full surface area to remove from the shallow edge, in [0, 1)
	 *        when area reduction is enabled and ignored otherwise
	 */
	public ApproxEvenlyGriddedSurface(FaultTrace upperFaultTrace, FaultTrace lowerFaultTrace, double aveGridSpacing,
			boolean aseisReducesArea, double aseismicSlipFactor) {
		this(Arrays.asList(upperFaultTrace, lowerFaultTrace), aveGridSpacing, aseisReducesArea, aseismicSlipFactor);
	}

	/**
	 * Builds a surface from two or more traces, with area reduction disabled and the aseismic slip factor set to zero.
	 *
	 * @param traces traces from shallowest to deepest, with corresponding ends and a common along-strike direction
	 * @param aveGridSpacing positive, finite target spacing in km
	 */
	public ApproxEvenlyGriddedSurface(List<? extends FaultTrace> traces, double aveGridSpacing) {
		this(traces, aveGridSpacing, false, 0d);
	}

	/**
	 * Builds a surface from upper and lower traces and any intermediate traces, with optional aseismic area reduction.
	 *
	 * @param traces two or more traces from shallowest to deepest, with corresponding ends and a common
	 *        along-strike direction
	 * @param aveGridSpacing positive, finite target spacing in km
	 * @param aseisReducesArea whether to apply the aseismic slip factor as an area reduction
	 * @param aseismicSlipFactor fraction of the full surface area to remove from the shallow edge, in [0, 1)
	 *        when area reduction is enabled and ignored otherwise
	 */
	public ApproxEvenlyGriddedSurface(List<? extends FaultTrace> traces, double aveGridSpacing,
			boolean aseisReducesArea, double aseismicSlipFactor) {
		Preconditions.checkArgument(Double.isFinite(aveGridSpacing) && aveGridSpacing > 0d,
				"Grid spacing must be positive and finite");
		Preconditions.checkArgument(traces != null && traces.size() >= 2, "At least two traces are required");
		if (aseisReducesArea)
			Preconditions.checkState(aseismicSlipFactor >= 0d && aseismicSlipFactor < 1d,
					"Bad aseismicSlipFactor=%s", aseismicSlipFactor);
		gridSpacingAlong = aveGridSpacing;
		gridSpacingDown = aveGridSpacing;
		sameGridSpacing = true;

		List<TraceSampler> samplers = new ArrayList<>(traces.size());
		double totalLength = 0d;
		boolean depthAffectsSampling = false;
		for (int i = 0; i < traces.size(); i++) {
			TraceSampler sampler = new TraceSampler(traces.get(i), "Trace " + (i + 1));
			samplers.add(sampler);
			totalLength += sampler.length();
			depthAffectsSampling |= sampler.hasDepthVariation;
		}
		FaultTrace upper = traces.get(0);
		upperFaultTrace = new FaultTrace(upper.getName());
		upperFaultTrace.addAll(upper);
		resampleAndValidateSamplers(samplers);

		int alongIntervals = Math.max(1, (int)Math.round(totalLength / traces.size() / aveGridSpacing));
		Location[][] rows = buildRows(samplers, aveGridSpacing, alongIntervals);
		if (depthAffectsSampling && alongIntervals > 1 && hasFoldedCell(rows)) {
			// A slight change in station spacing can avoid connecting points across a sharp along-strike bend.
			Location[][] coarser = buildRows(samplers, aveGridSpacing, alongIntervals - 1, false);
			if (coarser != null && !hasFoldedCell(coarser))
				rows = coarser;
		}
		int firstRow = aseisReducesArea && aseismicSlipFactor > 0d ? trimShallowArea(rows, aseismicSlipFactor) : 0;
		int cols = rows[0].length;
		setNumRowsAndNumCols(rows.length - firstRow, cols);
		for (int r = firstRow; r < rows.length; r++)
			for (int c = 0; c < cols; c++)
				super.set(r - firstRow, c, rows[r][c]);
	}

	private static Location[][] buildRows(List<TraceSampler> samplers, double aveGridSpacing, int alongIntervals) {
		return buildRows(samplers, aveGridSpacing, alongIntervals, true);
	}

	private static Location[][] buildRows(List<TraceSampler> samplers, double aveGridSpacing, int alongIntervals,
			boolean requireValidDepths) {
		int cols = alongIntervals + 1;
		int numBands = samplers.size() - 1;
		Location[][] controls = new Location[samplers.size()][];
		for (int i = 0; i < controls.length; i++)
			controls[i] = samplers.get(i).sample(alongIntervals).toArray(new Location[cols]);

		double[][] bandLengths = new double[cols][numBands];
		double[] summedBandLengths = new double[numBands];
		double totalWidth = 0d;
		for (int c = 0; c < cols; c++) {
			for (int band = 0; band < numBands; band++) {
				Location top = controls[band][c];
				Location bottom = controls[band + 1][c];
				if (bottom.depth < top.depth) {
					if (!requireValidDepths && bottom.depth + TRACE_DEPTH_TOLERANCE < top.depth)
						return null;
					validateTraceDepth(top, bottom, band + 1, c);
					bottom = new Location(bottom.lat, bottom.lon, top.depth);
					controls[band + 1][c] = bottom;
				}
				double length = Math.hypot(LocationUtils.horzDistance(top, bottom), bottom.depth - top.depth);
				bandLengths[c][band] = length;
				summedBandLengths[band] += length;
				totalWidth += length;
			}
		}
		int downIntervals = Math.max(numBands, (int)Math.round(totalWidth / cols / aveGridSpacing));
		Location[][] rows = new Location[downIntervals + 1][cols];
		int[] previousAllocation = null;
		for (int c = 0; c < cols; c++) {
			int[] allocation = allocateColumnIntervals(bandLengths[c], downIntervals);
			fillColumn(rows, controls, c, allocation);
			if (c > 0 && !Arrays.equals(previousAllocation, allocation) && hasFoldedCell(rows, c - 1)) {
				// Align the bends for the whole surface if the varying row indices would fold a cell.
				// Sums and averages give the same allocation since all bands have the same number of columns.
				int[] sharedAllocation = allocateColumnIntervals(summedBandLengths, downIntervals);
				for (int col = 0; col < cols; col++)
					fillColumn(rows, controls, col, sharedAllocation);
				break;
			}
			previousAllocation = allocation;
		}

		return rows;
	}

	private static boolean hasFoldedCell(Location[][] rows) {
		for (int c = 0; c < rows[0].length - 1; c++)
			if (hasFoldedCell(rows, c))
				return true;
		return false;
	}

	private static void fillColumn(Location[][] rows, Location[][] controls, int column, int[] allocation) {
		int row = 0;
		rows[row][column] = controls[0][column];
		for (int band = 0; band < allocation.length; band++) {
			Location top = controls[band][column];
			Location bottom = controls[band + 1][column];
			int intervals = allocation[band];
			if (intervals > 1) {
				LocationVector direction = LocationUtils.vector(top, bottom);
				for (int i = 1; i < intervals; i++)
					rows[++row][column] = interpolate(top, direction, (double)i / intervals);
			}
			rows[++row][column] = bottom;
		}
	}

	private static boolean hasFoldedCell(Location[][] rows, int left) {
		int right = left + 1;
		for (int r = 0; r < rows.length - 1; r++) {
			Location origin = rows[r][left];
			if (GriddedSurfaceUtils.isFoldedCell(Vector3D.ZERO, localVector(origin, rows[r][right]),
					localVector(origin, rows[r + 1][right]), localVector(origin, rows[r + 1][left])))
				return true;
		}
		return false;
	}

	/** Give each band one interval, then allocate extras to reduce the spread of interval lengths. */
	private static int[] allocateColumnIntervals(double[] lengths, int totalIntervals) {
		int[] intervals = new int[lengths.length];
		Arrays.fill(intervals, 1);
		if (lengths.length == 1) {
			intervals[0] = totalIntervals;
			return intervals;
		}
		for (int used = lengths.length; used < totalIntervals; used++) {
			int best = 0;
			double bestGain = -1d;
			for (int band = 0; band < lengths.length; band++) {
				int count = intervals[band];
				double length = lengths[band];
				// Splitting a band of length L into n equal intervals contributes L²/n to the
				// sum of squared interval lengths. Add the interval that reduces this sum the most.
				double gain = length * length / (count * (count + 1d));
				if (gain > bestGain) {
					bestGain = gain;
					best = band;
				}
			}
			intervals[best]++;
		}
		return intervals;
	}

	private static Location interpolate(Location start, LocationVector direction, double fraction) {
		double horizontal = direction.getHorzDistance() * fraction;
		Location point = horizontal == 0d ? start : LocationUtils.location(start, direction.getAzimuthRad(), horizontal);
		double depth = start.depth + direction.getVertDistance() * fraction;
		return new Location(point.lat, point.lon, depth);
	}

	/** Find the row interval containing the cut, then keep the requested area below it. */
	private static int trimShallowArea(Location[][] rows, double fractionRemoved) {
		double[] stripAreas = new double[rows.length - 1];
		double totalArea = 0d;
		for (int r = 0; r < stripAreas.length; r++) {
			stripAreas[r] = stripArea(rows[r], rows[r + 1]);
			totalArea += stripAreas[r];
		}
		Preconditions.checkState(totalArea > 0d && Double.isFinite(totalArea),
				"Cannot trim a surface without finite, positive area");

		double targetArea = (1d - fractionRemoved) * totalArea;
		double areaBelow = 0d;
		for (int r = stripAreas.length - 1; r >= 0; r--) {
			double strip = stripAreas[r];
			if (strip == 0d)
				continue;
			if (areaBelow + strip >= targetArea) {
				double remaining = targetArea - areaBelow;
				if (remaining >= strip)
					return r;
				// Interpolate from the deeper row toward the shallower one. One fraction across all columns
				// gives a continuous new upper edge. The deeper rows stay exactly where they were.
				Location[] shallow = rows[r];
				Location[] deep = rows[r + 1];
				LocationVector[] directions = new LocationVector[deep.length];
				for (int c = 0; c < deep.length; c++)
					directions[c] = LocationUtils.vector(deep[c], shallow[c]);
				Location[] cut = new Location[deep.length];
				double low = 0d;
				double high = 1d;
				for (int iteration = 0; iteration < 48; iteration++) {
					double fraction = 0.5 * (low + high);
					for (int c = 0; c < deep.length; c++)
						cut[c] = interpolate(deep[c], directions[c], fraction);
					double cutArea = stripArea(cut, deep);
					if (Math.abs(cutArea - remaining) <= 1e-10 * remaining)
						break;
					if (cutArea < remaining)
						low = fraction;
					else
						high = fraction;
				}
				rows[r] = cut;
				return r;
			}
			areaBelow += strip;
		}
		// The requested cut is too small to distinguish from the original edge in floating point.
		return 0;
	}

	private static double stripArea(Location[] upper, Location[] lower) {
		double area = 0d;
		for (int c = 0; c < upper.length - 1; c++)
			area += cellArea(upper[c], upper[c + 1], lower[c + 1], lower[c]);
		return area;
	}

	/** Area in km² using the diagonal from upper left to lower right. */
	private static double cellArea(Location upperLeft, Location upperRight, Location lowerRight, Location lowerLeft) {
		Vector3D along = localVector(upperLeft, upperRight);
		Vector3D diagonal = localVector(upperLeft, lowerRight);
		Vector3D down = localVector(upperLeft, lowerLeft);
		return 0.5 * (along.crossProduct(diagonal).getNorm() + diagonal.crossProduct(down).getNorm());
	}

	/** Sum the areas of all grid cells in km², using two triangles per cell. */
	@Override
	public synchronized double getArea() {
		if (area == null) {
			double total = 0d;
			for (int r = 0; r < numRows - 1; r++)
				for (int c = 0; c < numCols - 1; c++)
					total += cellArea(get(r, c), get(r, c + 1), get(r + 1, c + 1), get(r + 1, c));
			area = total;
		}
		return area;
	}

	/** Mean three-dimensional path length down the columns, in km. */
	@Override
	public synchronized double getAveWidth() {
		if (aveWidth == null) {
			double total = 0d;
			for (int c = 0; c < numCols; c++) {
				for (int r = 0; r < numRows - 1; r++) {
					Location a = get(r, c);
					Location b = get(r + 1, c);
					total += Math.hypot(LocationUtils.horzDistance(a, b), b.depth - a.depth);
				}
			}
			aveWidth = numCols == 0 ? 0d : total / numCols;
		}
		return aveWidth;
	}

	/**
	 * This explores an accuracy issue (final depth is right be lats and lons are more off)
	 */
	private static void test1(Location l1, Location l2) {
		System.out.println("TEST-1");
//		Location topLoc = new Location(-34.36338,-71.32979,50.0);
//		Location botLoc = new Location(-33.94507,-72.7105,10.0);
		double numSubdivisions=100;
		LocationVector dir = LocationUtils.vector(l1, l2);
		System.out.println("Azimuth p1 to p2: " + dir.getAzimuth());
		double horzIncr = dir.getHorzDistance()/numSubdivisions;
		double vertIncr = dir.getVertDistance()/numSubdivisions;  // minus sign because vertDist is pos up and depth is pos down
		dir.setHorzDistance(horzIncr);
		dir.setVertDistance(vertIncr);
		Location prevLoc = l1;
		for(int r=0;r<numSubdivisions;r++) {
			Location nextLoc = LocationUtils.location(prevLoc, dir);
			prevLoc = nextLoc;
		}
		double accuracyCheck = LocationUtils.linearDistanceFast(l2, prevLoc);
		System.out.println("Distance between actual and computed bottom point = "+(float)accuracyCheck);
		System.out.println("DeltaLat = "+ (float)((l2.getLatitude()-prevLoc.getLatitude())*111));
		System.out.println("DeltaLon = "+ (float)((l2.getLongitude()-prevLoc.getLongitude())*111));
		System.out.println("DeltaDepth = "+ (float)(l2.getDepth()-prevLoc.getDepth()));
		System.out.println("");
	}

	private static void test2(Location l1, Location l2) {
		System.out.println("TEST-2");
		double numSubdivisions=100;
		LocationVector dir = LocationUtils.vector(l1, l2);
		double horzIncr = dir.getHorzDistance()/numSubdivisions;
		double vertIncr = dir.getVertDistance()/numSubdivisions;  // minus sign because vertDist is pos up and depth is pos down
		dir.setHorzDistance(horzIncr);
		dir.setVertDistance(vertIncr);
		Location prevLoc = l1;
		for(int r=0;r<numSubdivisions;r++) {
			Location nextLoc = LocationUtils.location(prevLoc, dir);
			prevLoc = nextLoc;
			dir.setAzimuth(LocationUtils.azimuth(prevLoc, l2));
		}
		double accuracyCheck = LocationUtils.linearDistanceFast(l2, prevLoc);
		System.out.println("Distance between actual and computed bottom point = "+(float)accuracyCheck);
		System.out.println("DeltaLat = "+ (float)((l2.getLatitude()-prevLoc.getLatitude())*111));
		System.out.println("DeltaLon = "+ (float)((l2.getLongitude()-prevLoc.getLongitude())*111));
		System.out.println("DeltaDepth = "+ (float)(l2.getDepth()-prevLoc.getDepth()));
		System.out.println("");
	}


	/**
	 *  Add a Location to the grid - does the same thing as set except that it
	 *  ensures the object is a Location object.
	 *
	 * @param  row                                 The row to set this Location at.
	 * @param  column                              The column to set this Location at.
	 * @param  location                            The new location value.
	 * @exception  ArrayIndexOutOfBoundsException  Thrown if the row or column lies beyond the grid space indexes.
	 */
	public void setLocation( int row, int column, Location location ) {
		set(row, column, location);
	}


	@Override
	public void set(int row, int column, Location location) {
		super.set(row, column, location);
		avgDip = Double.NaN;
		avgStrike = Double.NaN;
		aveUpperDepth = Double.NaN;
		aveLowerDepth = Double.NaN;
		aveWidth = null;
		area = null;
		clearCache();
	}

	/** Shared by explicit-trace construction and GeoJSON completion. */
	static void validateTrace(FaultTrace trace, String label) {
		Preconditions.checkState(trace != null && trace.size() >= 2, "%s trace needs at least two locations", label);
		for (Location loc : trace)
			Preconditions.checkState(loc != null && Double.isFinite(loc.getLatitude())
					&& Double.isFinite(loc.getLongitude()) && Double.isFinite(loc.getDepth()) && loc.getDepth() >= 0d,
					"%s trace has an invalid location: %s", label, loc);
	}

	/** Use a spacing-independent check so loading and dynamically built sections agree. */
	static List<FaultTrace> resampleAndValidateTraces(List<FaultTrace> traces) {
		List<TraceSampler> samplers = new ArrayList<>(traces.size());
		for (int i = 0; i < traces.size(); i++)
			samplers.add(new TraceSampler(traces.get(i), "Trace " + (i + 1)));
		return resampleAndValidateSamplers(samplers);
	}

	private static List<FaultTrace> resampleAndValidateSamplers(List<TraceSampler> samplers) {
		int intervals = 10;
		for (TraceSampler sampler : samplers)
			intervals = Math.max(intervals, Math.max(sampler.trace.size() - 1, (int)Math.ceil(sampler.length())));
		List<FaultTrace> resampled = new ArrayList<>(samplers.size());
		for (int i = 0; i < samplers.size(); i++) {
			FaultTrace trace = samplers.get(i).sample(intervals);
			if (i > 0) {
				FaultTrace previous = resampled.get(i - 1);
				for (int c = 0; c <= intervals; c++)
					validateTraceDepth(previous.get(c), trace.get(c), i, c);
			}
			resampled.add(trace);
		}
		return resampled;
	}

	/**
	 * Places samples at equal intervals along the original trace using cumulative three-dimensional distance.
	 * Each segment's length combines its horizontal distance and its change in depth, both in km. A vertical
	 * segment therefore contributes its full depth change to the spacing.
	 * {@link org.opensha.commons.util.FaultUtils#resampleTrace(FaultTrace, int) FaultUtils.resampleTrace}
	 * sets the spacing from horizontal distance alone and interpolates depth at those sample locations.
	 */
	static final class TraceSampler {
		private final FaultTrace trace;
		private final double[] distances;
		private final LocationVector[] segments;
		private final boolean hasDepthVariation;

		TraceSampler(FaultTrace trace, String label) {
			validateTrace(trace, label);
			this.trace = trace;
			distances = new double[trace.size()];
			segments = new LocationVector[trace.size() - 1];
			boolean varies = false;
			for (int i = 0; i < segments.length; i++) {
				LocationVector segment = LocationUtils.vector(trace.get(i), trace.get(i + 1));
				segments[i] = segment;
				distances[i + 1] = distances[i] + Math.hypot(segment.getHorzDistance(), segment.getVertDistance());
				varies |= segment.getVertDistance() != 0d;
			}
			hasDepthVariation = varies;
		}

		double length() {
			return distances[distances.length - 1];
		}

		FaultTrace sample(int intervals) {
			FaultTrace sampled = new FaultTrace(trace.getName());
			sampled.add(trace.first());
			double length = length();
			int end = 1;
			for (int i = 1; i < intervals; i++) {
				if (length == 0d) {
					// A trace collapsed to a point still contributes a location in every column.
					sampled.add(trace.first());
					continue;
				}
				double target = station(i, intervals);
				while (distances[end] < target)
					end++;
				if (distances[end] == target) {
					sampled.add(trace.get(end));
				} else {
					double start = distances[end - 1];
					double fraction = (target - start) / (distances[end] - start);
					sampled.add(interpolate(trace.get(end - 1), segments[end - 1], fraction));
				}
			}
			sampled.add(trace.last());
			return sampled;
		}

		/** Cut the original polyline, retaining its vertices and sharing each cut between neighbors. */
		List<FaultTrace> split(int count) {
			FaultTrace cuts = sample(count);
			List<FaultTrace> pieces = new ArrayList<>(count);
			int vertex = 1;
			for (int i = 0; i < count; i++) {
				FaultTrace piece = new FaultTrace(trace.getName());
				piece.add(cuts.get(i));
				double start = station(i, count);
				double end = station(i + 1, count);
				while (vertex < trace.size() - 1 && distances[vertex] < end) {
					if (distances[vertex] > start)
						piece.add(trace.get(vertex));
					vertex++;
				}
				piece.add(cuts.get(i + 1));
				pieces.add(piece);
			}
			return pieces;
		}

		private double station(int index, int intervals) {
			return length() * ((double)index / intervals);
		}
	}

	private static void validateTraceDepth(Location upper, Location lower, int upperTraceNumber, int station) {
		Preconditions.checkState(lower.depth + TRACE_DEPTH_TOLERANCE >= upper.depth,
				"Trace %s is above trace %s at station %s: %s < %s km",
				upperTraceNumber + 1, upperTraceNumber, station, lower.depth, upper.depth);
	}

	public void writeXYZ_toFile(String fileName) {
		try{
			FileWriter fw = new FileWriter(fileName);
			fw.write("lat\tlon\tdepth\n");
			Iterator<Location> it = this.getLocationsIterator();
			while(it.hasNext()) {
				Location loc = (Location) it.next();
				fw.write(loc.getLatitude()+"\t"+loc.getLongitude()+"\t"+loc.getDepth()+"\n");
			}	
			fw.close();
		}catch(Exception e) {
			e.printStackTrace();
		}

	}
	
	/**
	 * @return mean three-dimensional distance in km between adjacent nodes along strike, across all rows
	 */
	public double computeAveGridSpacingAlongStrike() {
		double aveDist=0;
		int num = 0;
		for(int r=0; r<numRows;r++)
			for(int c=0; c<numCols-1; c++) {
				aveDist += LocationUtils.linearDistanceFast(getLocation(r, c), getLocation(r, c+1));
				num +=1;
			}
		return aveDist/num;
	}
	
	
	/**
	 * @return mean three-dimensional distance in km between adjacent nodes down dip, across all columns
	 */
	public double computeAveGridSpacingDownDip() {
		double aveDist=0;
		int num = 0;
		for(int c=0; c<numCols; c++)
			for(int r=0; r<numRows-1;r++) {
				aveDist += LocationUtils.linearDistanceFast(getLocation(r, c), getLocation(r+1, c));
				num +=1;
			}
		return aveDist/num;
	}

	
	/**
	 * @param args
	 */
	public static void main(String[] args) {
		
//		//these traces come from the file "sub-ch9-z4.in" from the NSHMP 2008 model (South America subduction zone)
//		FaultTrace topTrace = new FaultTrace(null);
//		
//		topTrace.addLocation(-33.9450824793, -72.710497654, 10.);
//		topTrace.addLocation(-33.7588818362, -72.6388800048, 10.);
//		topTrace.addLocation(-33.5399999996, -72.5818237309, 10.);
//		topTrace.addLocation(-32.9000000001, -72.4949902347, 10.);
//		topTrace.addLocation(-31.9400000003, -72.4908227539, 10.);
//		topTrace.addLocation(-30.2999999998, -72.3911303709, 10.);
//		topTrace.addLocation(-29.9600000004, -72.3579357913, 10.);
//		topTrace.addLocation(-29.2320361332, -72.2279632571, 10.);
//		topTrace.addLocation(-28.0045263675, -71.9045263674, 10.);
//		topTrace.addLocation(-26.8599999996, -71.6779882813, 10.);
//		topTrace.addLocation(-25.9555615232, -71.584437256, 10.);
//		topTrace.addLocation(-25.1200000003, -71.4298706053, 10.);
//		topTrace.addLocation(-24.7841723632, -71.3841735843, 10.);
//		topTrace.addLocation(-23.0199999996, -71.2632910159, 10.);
//		topTrace.addLocation(-22.22, -71.1589331058, 10.);
//		topTrace.addLocation(-21.8942095629, -71.1322380371, 10.);
//
//		FaultTrace botTrace = new FaultTrace(null);
//
//		botTrace.addLocation(-34.3633763178, -71.3297920084, 50.);
//		botTrace.addLocation(-34.02, -71.1744982909, 50.);
//		botTrace.addLocation(-33.7199999999, -71.0928930662, 50.);
//		botTrace.addLocation(-33.4399999999, -71.0548120114, 50.);
//		botTrace.addLocation(-32.6400000002, -70.993572998, 50.);
//		botTrace.addLocation(-32.2813330081, -70.9813330075, 50.);
//		botTrace.addLocation(-31.9799999997, -70.9924999998, 50.);
//		botTrace.addLocation(-31.3460058597, -71.1060070798, 50.);
//		botTrace.addLocation(-31.093046875, -71.1330468748, 50.);
//		botTrace.addLocation(-30.8200000004, -71.1281042477, 50.);
//		botTrace.addLocation(-30.5200000003, -71.0938342283, 50.);
//		botTrace.addLocation(-29.6231591798, -70.9168408208, 50.);
//		botTrace.addLocation(-28.1739575199, -70.5260412594, 50.);
//		botTrace.addLocation(-26.872775879, -70.2672241207, 50.);
//		botTrace.addLocation(-26.2200000001, -70.1064562992, 50.);
//		botTrace.addLocation(-25.9844946293, -70.0644934082, 50.);
//		botTrace.addLocation(-25.7599999999, -70.0563464355, 50.);
//		botTrace.addLocation(-25.1999999999, -70.0945446773, 50.);
//		botTrace.addLocation(-24.9400000001, -70.0942907718, 50.);
//		botTrace.addLocation(-22.5600000003, -69.8766857908, 50.);
//		botTrace.addLocation(-22.0599999998, -69.855518799, 50.);
//		botTrace.addLocation(-21.5010148695, -69.8649200561, 50.);
//		
//		ApproxEvenlyGriddedSurface surf = new ApproxEvenlyGriddedSurface(topTrace,botTrace,5);
////		surf.writeXYZ_toFile("dev/scratch/ned/hereItIs.txt");
//		
//		System.out.println ("AveGridSpacingAlongStrike="+surf.computeAveGridSpacingAlongStrike());
//		System.out.println ("AveGridSpacingDownDip="+surf.computeAveGridSpacingDownDip());
//		
//		surf.test();

		// lat aligned
		Location top1 = new Location(20.0,0.0,10.0);
		Location bot1 = new Location(40.0,0.0,50.0);
		
		// ln aligned
		Location top2 = new Location(40.0,0.0,10.0);
		Location bot2 = new Location(40.0,20.0,50.0);

		test1(top1, bot1);
		test1(top2, bot2);
		
		test2(top1, bot1);
		test2(top2, bot2);
		
	
	}


	/**
	 * @return area-weighted mean of the local dips at cell centers, in degrees from horizontal
	 */
	@Override
	public synchronized double getAveDip() {
		if (Double.isNaN(avgDip)) calculateAverageOrientation();
		return avgDip;
	}

	/**
	 * @return azimuth 90 degrees clockwise from {@link #getAveStrike()}, in degrees clockwise from north
	 */
	@Override
	public double getAveDipDirection() {
		return (getAveStrike()+90d)%360d;
	}

	// Relative to summed cell area, so tiny surfaces and nearly horizontal
	// surfaces use the same criterion for an undefined representative direction.
	// Also absorb small differences between the cells' local geographic frames.
	private static final double DIRECTION_RESULTANT_TOLERANCE = 1e-8;
	// Within about 0.0000006 degrees of vertical, retain the grid winding
	// rather than deriving a normal sign from roundoff in its Z component.
	private static final double VERTICAL_NORMAL_TOLERANCE = 1e-8;

	/** Compute both summaries together from actual nodes, including any intermediate rows. */
	private void calculateAverageOrientation() {
		Preconditions.checkState(numRows >= 2 && numCols >= 2,
				"Average orientation requires at least two rows and columns");
		double totalArea = 0d, weightedDip = 0d, east = 0d, north = 0d;
		for (int r=0; r<numRows-1; r++) {
			for (int c=0; c<numCols-1; c++) {
				// a,b,c,d run clockwise around the cell, starting at its upper left.
				// Express all edges in one local east/north/up frame, in km.
				Location a = getLocation(r, c);
				Vector3D b = localVector(a, getLocation(r, c+1));
				Vector3D cornerC = localVector(a, getLocation(r+1, c+1));
				Vector3D d = localVector(a, getLocation(r+1, c));
				Vector3D along = b.add(cornerC.subtract(d)).scalarMultiply(0.5);
				Vector3D down = d.add(cornerC.subtract(b)).scalarMultiply(0.5);
				Vector3D normal = down.crossProduct(along);
				double area = normal.getNorm();
				Preconditions.checkState(Double.isFinite(area), "Nonfinite cell geometry at (%s,%s)", r, c);
				if (area == 0d) continue; // fully collapsed cells contribute no surface
				if (normal.getZ() < -VERTICAL_NORMAL_TOLERANCE*area)
					normal = normal.negate();
				double dip = Math.toDegrees(Math.atan2(Math.hypot(normal.getX(), normal.getY()),
						Math.abs(normal.getZ())));
				totalArea += area;
				weightedDip += area*dip;
				// area times unit normal is just the unnormalized cross product.
				east += normal.getX();
				north += normal.getY();
			}
		}
		Preconditions.checkState(totalArea > 0d, "Cannot average orientation of a zero-area surface");
		double strike;
		if (Math.hypot(east, north) > DIRECTION_RESULTANT_TOLERANCE*totalArea) {
			// Strike is 90 degrees counterclockwise from the horizontal normal.
			strike = Math.toDegrees(Math.atan2(-north, east));
		} else {
			FaultTrace upper = getRowAsTrace(0);
			// A triangular tip can collapse the entire upper edge. In that case
			// use the lower edge for the otherwise undefined direction convention.
			FaultTrace edge = upper.getTraceLength() > 0d ? upper : getRowAsTrace(numRows-1);
			strike = edge.getAveStrike();
			Preconditions.checkState(Double.isFinite(strike), "No edge strike for orientation fallback");
		}
		// The weighted mean is mathematically in [0,90]; summation roundoff
		// can put an exactly vertical surface a few ulps above 90.
		avgDip = Math.min(90d, Math.max(0d, weightedDip/totalArea));
		avgStrike = (strike%360d+360d)%360d;
	}

	/** Local tangent-plane vector, with depth positive down converted to Z positive up. */
	private static Vector3D localVector(Location origin, Location point) {
		Preconditions.checkState(origin != null && point != null, "Surface has missing grid locations");
		LocationVector vector = LocationUtils.vector(origin, point);
		double azimuth = vector.getAzimuthRad();
		return new Vector3D(vector.getHorzDistance()*Math.sin(azimuth),
				vector.getHorzDistance()*Math.cos(azimuth), origin.getDepth()-point.getDepth());
	}

	/** @return mean depth in km of the top grid row, after any aseismic area reduction */
	@Override
	public synchronized double getAveRupTopDepth() {
		if (!Double.isNaN(aveUpperDepth))
			return aveUpperDepth;
		double aveDepth = 0;
		FaultTrace topTrace = getRowAsTrace(0);
		for(Location loc:topTrace)
			aveDepth += loc.getDepth();
		aveUpperDepth = aveDepth/topTrace.size();
		return aveUpperDepth;
	}
	
	/** @return mean depth in km of the bottom grid row */
	public synchronized double getAveRupBottomDepth() {
		if (!Double.isNaN(aveLowerDepth))
			return aveLowerDepth;
		double aveDepth = 0;
		FaultTrace botTrace = getRowAsTrace(numRows-1);
		for(Location loc:botTrace)
			aveDepth += loc.getDepth();
		aveLowerDepth = aveDepth/botTrace.size();
		return aveLowerDepth;
	}


	/**
	 * @return representative right-hand-rule strike of the grid, in degrees clockwise from north
	 */
	@Override
	public synchronized double getAveStrike() {
		if (Double.isNaN(avgStrike)) calculateAverageOrientation();
		return avgStrike;
	}


	/**
	 * @return the original upper trace, even if the grid was trimmed, or the top row of a directly populated grid
	 */
	@Override
	public FaultTrace getUpperEdge() {
		return upperFaultTrace == null ? getRowAsTrace(0) : upperFaultTrace;
	}


	@Override
	protected AbstractEvenlyGriddedSurface getNewInstance() {
		return new ApproxEvenlyGriddedSurface(getNumRows(), getNumCols(), gridSpacingAlong);
	}

/*
 16 Zone 4 top 4
-33.9450824793 -72.710497654 10.
-33.7588818362 -72.6388800048 10.
-33.5399999996 -72.5818237309 10.
-32.9000000001 -72.4949902347 10.
-31.9400000003 -72.4908227539 10.
-30.2999999998 -72.3911303709 10.
-29.9600000004 -72.3579357913 10.
-29.2320361332 -72.2279632571 10.
-28.0045263675 -71.9045263674 10.
-26.8599999996 -71.6779882813 10.
-25.9555615232 -71.584437256 10.
-25.1200000003 -71.4298706053 10.
-24.7841723632 -71.3841735843 10.
-23.0199999996 -71.2632910159 10.
-22.22 -71.1589331058 10.
-21.8942095629 -71.1322380371 10.
22 bottom 4
-34.3633763178 -71.3297920084 50.
-34.02 -71.1744982909 50.
-33.7199999999 -71.0928930662 50.
-33.4399999999 -71.0548120114 50.
-32.6400000002 -70.993572998 50.
-32.2813330081 -70.9813330075 50.
-31.9799999997 -70.9924999998 50.
-31.3460058597 -71.1060070798 50.
-31.093046875 -71.1330468748 50.
-30.8200000004 -71.1281042477 50.
-30.5200000003 -71.0938342283 50.
-29.6231591798 -70.9168408208 50.
-28.1739575199 -70.5260412594 50.
-26.872775879 -70.2672241207 50.
-26.2200000001 -70.1064562992 50.
-25.9844946293 -70.0644934082 50.
-25.7599999999 -70.0563464355 50.
-25.1999999999 -70.0945446773 50.
-24.9400000001 -70.0942907718 50.
-22.5600000003 -69.8766857908 50.
-22.0599999998 -69.855518799 50.
-21.5010148695 -69.8649200561 50.
 
 */

}
