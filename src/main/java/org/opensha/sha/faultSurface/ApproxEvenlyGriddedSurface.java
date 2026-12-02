/**
 * 
 */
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
import org.opensha.commons.util.FaultUtils;
import org.opensha.sha.faultSurface.utils.GriddedSurfaceUtils;

import com.google.common.base.Preconditions;

/**
 * An approximately evenly gridded surface, where gridSpacing represents an average value.
 * Column order follows the supplied upper trace, including locally left-dipping
 * subsections. Physical strike/dip are calculated independently from cell geometry.
 * Rx follows the stored upper-trace direction, preserving the parent's sign
 * convention even where a subsection's physical dip direction changes sides.
 * 
 * We could add methods here like: getMinGridSpacing(), getMaxGridSpacing(), etc.
 * @author field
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
	 * This constructor creates a blank surface enabling the user to populate the surface any way they want
	 * @param numRows
	 * @param numCols
	 * @param aveGridSpacing
	 */
	public ApproxEvenlyGriddedSurface(int numRows,int numCols, double aveGridSpacing) {
		Preconditions.checkArgument(Double.isFinite(aveGridSpacing) && aveGridSpacing > 0d,
				"Grid spacing must be positive and finite");
		setNumRowsAndNumCols(numRows, numCols);
		gridSpacingAlong = aveGridSpacing;
		gridSpacingDown = aveGridSpacing;
		sameGridSpacing = true;
	}


	/** Construct a surface from upper and lower traces, with no aseismic reduction. */
	public ApproxEvenlyGriddedSurface(FaultTrace upperFaultTrace, FaultTrace lowerFaultTrace, double aveGridSpacing) {
		this(upperFaultTrace, lowerFaultTrace, aveGridSpacing, false, 0d);
	}

	/** Construct a surface from upper and lower traces, optionally trimming its shallow area. */
	public ApproxEvenlyGriddedSurface(FaultTrace upperFaultTrace, FaultTrace lowerFaultTrace, double aveGridSpacing,
			boolean aseisReducesArea, double aseismicSlipFactor) {
		this(Arrays.asList(upperFaultTrace, lowerFaultTrace), aveGridSpacing, aseisReducesArea, aseismicSlipFactor);
	}

	/** Construct a surface from two or more traces in order from shallowest to deepest. */
	public ApproxEvenlyGriddedSurface(List<? extends FaultTrace> traces, double aveGridSpacing) {
		this(traces, aveGridSpacing, false, 0d);
	}

	/**
	 * Match trace points by fraction of three-dimensional along-strike length, then interpolate down dip
	 * between adjacent traces. The upper trace gives the column direction, including for locally left-dipping
	 * subsections.
	 *
	 * The average down-dip column length sets one row count for the surface. Each column allocates its
	 * intervals by the lengths between its control points, keeping at least one interval per band. Every
	 * control point is retained, but neighboring columns can place it on different rows. A grid cell can
	 * therefore span a bend, and an aseismic cut can cross a control trace partway along strike.
	 * If a change in allocation would fold a cell, use a common allocation based on average band lengths.
	 * If sampling depth-varying traces folds the grid, also try one fewer along-strike interval.
	 *
	 * @param traces two or more traces in order from shallowest to deepest
	 * @param aveGridSpacing target spacing in km
	 * @param aseisReducesArea whether to trim a fraction of the area from the shallow edge
	 * @param aseismicSlipFactor fraction of the gridded surface area to remove, in [0, 1) when trimming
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
		FaultTrace reference = null;
		double totalLength = 0d;
		boolean depthAffectsSampling = false;
		for (int i = 0; i < traces.size(); i++) {
			FaultTrace trace = traces.get(i);
			validateTrace(trace, "Trace " + (i + 1));
			double horizontalLength = trace.getTraceLength();
			boolean hasStrike = horizontalLength > 0d;
			// If the upper trace has no horizontal direction, use the first trace that does.
			if (reference == null && hasStrike)
				reference = trace;
			if (reference != null && hasStrike && reference != trace)
				trace = alignLowerTrace(reference, trace);
			TraceSampler sampler = new TraceSampler(trace);
			samplers.add(sampler);
			totalLength += sampler.length();
			depthAffectsSampling |= sampler.hasDepthVariation;
		}
		FaultTrace upper = traces.get(0);
		upperFaultTrace = new FaultTrace(upper.getName());
		upperFaultTrace.addAll(upper);
		resampleAndValidateTraces(samplers);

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
	public static void test1(Location l1, Location l2) {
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

	public static void test2(Location l1, Location l2) {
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

	/** Match lower ends to upper ends without changing the authoritative upper direction. */
	static FaultTrace alignLowerTrace(FaultTrace upper, FaultTrace lower) {
		if (FaultUtils.getAbsAngleDiff(upper.getAveStrike(), lower.getAveStrike()) <= 90d
				|| upper.getTraceLength() == 0d || lower.getTraceLength() == 0d)
			return lower;
		FaultTrace aligned = new FaultTrace(lower.getName());
		aligned.addAll(lower);
		aligned.reverse();
		return aligned;
	}

	/** Use a spacing-independent check so loading and dynamically built sections agree. */
	static FaultTrace[] resampleAndValidateTraces(FaultTrace upper, FaultTrace lower) {
		validateTrace(upper, "Upper");
		validateTrace(lower, "Lower");
		List<TraceSampler> samplers = List.of(new TraceSampler(upper), new TraceSampler(lower));
		List<FaultTrace> resampled = resampleAndValidateTraces(samplers);
		return resampled.toArray(new FaultTrace[2]);
	}

	private static List<FaultTrace> resampleAndValidateTraces(List<TraceSampler> samplers) {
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

	/** Sample by cumulative distance, with depth and horizontal distance both measured in km. */
	private static final class TraceSampler {
		private final FaultTrace trace;
		private final double[] distances;
		private final LocationVector[] segments;
		private final boolean hasDepthVariation;

		TraceSampler(FaultTrace trace) {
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
				double target = length * ((double)i / intervals);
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
	 * This computes the average grid spacing for adjacent locations along strike (averaged over all rows as well)
	 * @return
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
	 * This computes the average grid spacing for adjacent locations down dip (averaged over all cols as well)
	 * @return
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
	 * Area-weighted mean of local cell-center dips, in degrees. Each cell uses
	 * the tangent at its bilinear center; its Jacobian magnitude is the exact
	 * area for a planar quadrilateral and a midpoint area estimate for a warped
	 * cell. This is a mean local dip, not the dip of a fitted plane.
	 */
	@Override
	public synchronized double getAveDip() {
		if (Double.isNaN(avgDip)) calculateAverageOrientation();
		return avgDip;
	}

	/**
	 * Azimuth of the area-weighted horizontal cell normals (degrees clockwise
	 * from north). Nonvertical normals point upward; grid winding sets the side of a vertical
	 * fault, avoiding sign flips from roundoff in a nearly zero Z component.
	 * Horizontal cells carry no direction weight. If directions cancel, use
	 * upper-edge strike + 90 degrees as a convention, not a measured direction.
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
	 * Area-weighted representative right-hand-rule strike. Dip direction is
	 * derived from this cached value. If the horizontal normals cancel, use
	 * the edge-strike convention documented by {@link #getAveDipDirection()}.
	 */
	@Override
	public synchronized double getAveStrike() {
		if (Double.isNaN(avgStrike)) calculateAverageOrientation();
		return avgStrike;
	}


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
