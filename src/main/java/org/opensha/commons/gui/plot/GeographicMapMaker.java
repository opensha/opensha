package org.opensha.commons.gui.plot;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;

import org.jfree.chart.annotations.XYAnnotation;
import org.jfree.chart.title.PaintScaleLegend;
import org.jfree.chart.ui.RectangleAnchor;
import org.jfree.chart.ui.RectangleEdge;
import org.jfree.data.Range;
import org.opensha.commons.data.function.DefaultXY_DataSet;
import org.opensha.commons.data.function.XY_DataSet;
import org.opensha.commons.data.xyz.GeoDataSet;
import org.opensha.commons.data.xyz.GriddedGeoDataSet;
import org.opensha.commons.geo.Location;
import org.opensha.commons.geo.LocationList;
import org.opensha.commons.geo.LocationUtils;
import org.opensha.commons.geo.LocationVector;
import org.opensha.commons.geo.Region;
import org.opensha.commons.geo.json.Feature;
import org.opensha.commons.geo.json.FeatureCollection;
import org.opensha.commons.geo.json.FeatureProperties;
import org.opensha.commons.geo.json.Geometry;
import org.opensha.commons.geo.json.Geometry.LineString;
import org.opensha.commons.geo.json.Geometry.Polygon;
import org.opensha.commons.gui.plot.jfreechart.xyzPlot.XYZPlotSpec;
import org.opensha.commons.mapping.PoliticalBoundariesData;
import org.opensha.commons.util.ColorUtils;
import org.opensha.commons.util.ComparablePairing;
import org.opensha.commons.util.DataUtils.MinMaxAveTracker;
import org.opensha.commons.util.ExceptionUtils;
import org.opensha.commons.util.cpt.CPT;
import org.opensha.sha.earthquake.faultSysSolution.ruptures.Jump;
import org.opensha.sha.faultSurface.FaultSection;
import org.opensha.sha.faultSurface.FaultTrace;
import org.opensha.sha.faultSurface.RuptureSurface;
import org.opensha.sha.faultSurface.StirlingGriddedSurface;
import org.opensha.sha.faultSurface.utils.GriddedSurfaceUtils;

import com.google.common.base.Preconditions;
import com.google.common.primitives.Doubles;

public class GeographicMapMaker {
	
	protected Region region;
	protected Location regionCenter;
	
	public static final int PLOT_WIDTH_PIXELS_DEFAULT = 800;
	public static final double PLOT_WIDTH_INCHES_DEFAULT = 7d;
	public static final boolean PLOT_PRINT_SIZING_DEFRAULT = false;
	public static PlotPreferences PLOT_PREFS_SCREEN_DEFAULT = PlotPreferences.getDefaultScreenFigurePrefs();
	public static PlotPreferences PLOT_PREFS_PRINT_DEFAULT = PlotPreferences.getDefaultPrintFigurePrefs();
	static {
		PLOT_PREFS_PRINT_DEFAULT.setSizeScalar(0.5d);
		// allowing multiline titles can mess up the dynamic lat/lon scaling step
		PLOT_PREFS_PRINT_DEFAULT.setTitleMaxLines(1);
		PLOT_PREFS_SCREEN_DEFAULT.setTitleMaxLines(1);
	}
	
	/*
	 * General line styles
	 */
	protected PlotCurveCharacterstics politicalBoundaryChar = new PlotCurveCharacterstics(PlotLineType.SOLID, 1f, Color.GRAY);
	protected PlotCurveCharacterstics sectOutlineChar = new PlotCurveCharacterstics(PlotLineType.SOLID, 1f, Color.LIGHT_GRAY);
	protected PlotCurveCharacterstics sectTraceChar = new PlotCurveCharacterstics(PlotLineType.SOLID, 1f, Color.DARK_GRAY);
	protected PlotCurveCharacterstics sectPolyChar = new PlotCurveCharacterstics(PlotLineType.POLYGON_SOLID, 1f, new Color(127, 127, 127, 26));
	protected PlotCurveCharacterstics regionOutlineChar = null;
	protected boolean plotRectangularRegionOutlines = false;
	
	/*
	 * General plot settings
	 */
	protected boolean legendVisible = true;
	protected RectangleAnchor insetLegendLocation = null;
	protected boolean skipNaNs = false;
	protected boolean writePDFs = true;
	protected boolean writeGeoJSON = true;
	protected boolean sort = true;
	protected boolean reverseSort = false;
	protected boolean axisLabels = true;
	protected boolean axisTicks = true;
	private boolean plotRegionsAboveFaults = false;
	protected Boolean absoluteSort = null;
	
	protected boolean printSizing = false;
	protected int widthPixelsDefault = PLOT_WIDTH_PIXELS_DEFAULT;
	protected double widthInchesDefault = PLOT_WIDTH_INCHES_DEFAULT;
	protected PlotPreferences screenPrefs = PLOT_PREFS_SCREEN_DEFAULT.clone();
	protected PlotPreferences printPrefs = PLOT_PREFS_PRINT_DEFAULT.clone();
	private int printDPI = 300;
	
	/*
	 * Fault sections and cached surfaces/traces
	 */
	protected List<? extends FaultSection> sects;
	protected Map<FaultSection, Integer> sectIndexMap;
	protected List<LocationList> sectUpperEdges;
	protected List<LocationList> sectPerimeters;
	protected boolean plotAseisReducedSurfaces = false;
	protected Boolean fillSurfaces = null;
	/**
	 * true if any fault sections have section index >= 1
	 */
	protected boolean hasSectsDD = false;
	protected boolean fillVertialSurfaces = false;
	protected boolean plotTracesForFilledSurfaces = true;
	protected boolean colorTracesForFilledSurfaces = false;
	protected boolean plotOutlinesForFilledSurfaces = true;
	protected boolean plotAllSectPolys = false;
	protected boolean plotProxySectPolys = true;
	protected boolean plotSectPolysOnTop = false;
	protected boolean plotSectsOnTop = false;
	
	/*
	 * General plot items
	 */
	protected XY_DataSet[] politicalBoundaries;
	
	/*
	 * Fault section colors/scalars
	 */
	// section scalars
	protected List<Double> sectScalars;
	protected List<Double> sectSortables;
	protected CPT sectScalarCPT;
	protected String sectScalarLabel;
	protected float sectScalarThickness = 3f;
	protected PlotCurveCharacterstics sectNaNChar;

	// section colors
	protected List<Color> sectColors = null;
	protected List<Double> sectColorComparables;
	protected CPT sectColorsCPT;
	protected String sectColorsLabel;

	// section chars
	protected List<PlotCurveCharacterstics> sectChars = null;
	protected List<Double> sectCharsComparables;
	protected CPT sectCharsCPT;
	protected String sectCharsLabel;

	// highlighted sections
	protected Collection<FaultSection> highlightSections;
	protected PlotCurveCharacterstics highlightTraceChar;
	
	/*
	 * Jumps between fault sections
	 * 
	 */
	// jumps (solid color)
	protected List<Collection<Jump>> jumpLists;
	protected List<Color> jumpColors;
	protected List<String> jumpLabels;
	protected float jumpLineThickness = 3f;

	// jumps (scalar values)
	protected List<Jump> scalarJumps;
	protected List<Double> scalarJumpValues;
	protected CPT scalarJumpsCPT;
	protected String scalarJumpsLabel;
	private Map<Jump, FeatureProperties> jumpProperties;
	
	/**
	 * Scatter data
	 */
	protected List<Location> scatterLocs;
	protected List<FeatureProperties> scatterProps;
	protected List<Double> scatterScalars;
	protected List<PlotCurveCharacterstics> scatterChars;
	protected CPT scatterScalarCPT;
	protected String scatterScalarLabel;
	protected Color scatterColor;
	protected PlotSymbol scatterSymbol = PlotSymbol.FILLED_TRIANGLE;
	protected float scatterSymbolWidth = 5f;
	protected PlotSymbol scatterOutline = PlotSymbol.TRIANGLE;
	protected Color scatterOutlineColor = new Color(0, 0, 0, 127);
	
	/**
	 * Lines
	 */
	protected List<LocationList> lines;
	protected Color linesColor;
	protected List<Color> lineColors;
	protected List<PlotCurveCharacterstics> lineChars;
	protected float lineThickness = 2f;
	
	/**
	 * Arrows
	 */
	protected List<LocationList> arrows;
	protected Color arrowColor;
	protected Color arrowheadColor;
	protected double arrowheadLenKM;
	protected List<Color> arrowColors;
	protected float arrowThickness = 2f;
	protected float arrowheadThickness = 2f;
	protected double arrowAngle = 35d;
	protected boolean fillArrowheads = false;
	protected Color arrowheadOutlineColor;
	protected float arrowheadOutlineThickness;
	protected boolean closeArrowheads = false;
	
	/*
	 * Gridded (XYZ) data
	 */
	protected GeoDataSet xyzData;
	protected CPT xyzCPT;
	protected String xyzLabel;

	/*
	 * Inset region outlies
	 */
	protected List<? extends Region> insetRegions;
	protected List<PlotCurveCharacterstics> insetRegionOutlineChars;
	protected List<Color> insetRegionFillColors;
	protected double insetRegionFillOpacity;

	/*
	 * Extra legend items
	 */
	protected List<String> customLegendLabels;
	protected List<PlotCurveCharacterstics> customLegendChars;
	
	protected RectangleEdge cptEdge = RectangleEdge.BOTTOM;
	
	/**
	 * Annotations
	 */
	private List<XYAnnotation> annotations;
	
	/*
	 * GeoJSON features
	 */
	protected List<Feature> features;
	
	/*
	 * Caches
	 */
	protected List<RuptureSurface> sectSurfs;
	protected List<Location> surfMiddles;
	
	public GeographicMapMaker(Region region) {
		this(region, PoliticalBoundariesData.loadDefaultOutlines(region));
	}
	
	public GeographicMapMaker(List<? extends FaultSection> sects) {
		this(buildBufferedRegion(sects), sects);
	}
	
	public GeographicMapMaker(Region region, List<? extends FaultSection> sects) {
		this(region);
		setFaultSections(sects);
	}
	
	public GeographicMapMaker(Region region, XY_DataSet[] politicalBoundaries) {
		setRegion(region);
		this.politicalBoundaries = politicalBoundaries;
	}
	
	public static Region buildBufferedRegion(Collection<? extends FaultSection> sects) {
		MinMaxAveTracker latTrack = new MinMaxAveTracker();
		MinMaxAveTracker lonTrack = new MinMaxAveTracker();
		for (FaultSection sect : sects) {
			for (Location loc : bufferPerimLocsForSect(sect)) {
				latTrack.addValue(loc.getLatitude());
				lonTrack.addValue(loc.getLongitude());
			}
		}
		double minLat = Math.floor(latTrack.getMin()-0.05);
		double maxLat = Math.ceil(latTrack.getMax()+0.05);
		double minLon = Math.floor(lonTrack.getMin()-0.05);
		double maxLon = Math.ceil(lonTrack.getMax()+0.05);
		return new Region(new Location(minLat, minLon), new Location(maxLat, maxLon));
	}
	
	private static LocationList bufferPerimLocsForSect(FaultSection sect) {
		RuptureSurface surf = sect.getFaultSurface(1d);
		if (surf != null) {
			try {
				return surf.getPerimeter();
			} catch (Exception e) {}
			try {
				return surf.getEvenlyDiscritizedPerimeter();
			} catch (Exception e) {}
		}
		return sect.getFaultTrace();
	}
	
	public static Region buildBufferedRegion(Collection<? extends FaultSection> sects, double buffDistKM, boolean fullPerims) {
		MinMaxAveTracker latTrack = new MinMaxAveTracker();
		MinMaxAveTracker lonTrack = new MinMaxAveTracker();
		for (FaultSection sect : sects) {
			if (fullPerims) {
				for (Location loc : sect.getFaultSurface(1d).getPerimeter()) {
					latTrack.addValue(loc.getLatitude());
					lonTrack.addValue(loc.getLongitude());
				}
			} else {
				for (Location loc : sect.getFaultTrace()) {
					latTrack.addValue(loc.getLatitude());
					lonTrack.addValue(loc.getLongitude());
				}
			}
		}
		double minLat = latTrack.getMin();
		double maxLat = latTrack.getMax();
		double minLon = lonTrack.getMin();
		double maxLon = lonTrack.getMax();
		Location lowLeft = new Location(minLat, minLon);
		Location upRight = new Location(maxLat, maxLon);
		lowLeft = LocationUtils.location(lowLeft, 5d*Math.PI/4d, buffDistKM);
		upRight = LocationUtils.location(upRight, 1d*Math.PI/4d, buffDistKM);
		return new Region(lowLeft, upRight);
	}
	
	public void setFaultSections(List<? extends FaultSection> sects) {
		clearFaultSections();
		if (sects != null) {
			this.sects = sects;
			this.sectIndexMap = new HashMap<>();
			
			hasSectsDD = false;
			for (int s=0; s<sects.size(); s++) {
				FaultSection sect = sects.get(s);
				sectIndexMap.put(sect, s);
				hasSectsDD |= sect.getSubSectionIndexDownDip() > 0;
			}
			
			Preconditions.checkState(sectIndexMap.size() == sects.size(), "Duplicate section ID?");
		}
	}
	
	/**
	 * Clears fault section data and all stored scalars/colors for them
	 */
	public void clearFaultSections() {
		this.sects = null;
		this.sectIndexMap = null;
		this.sectUpperEdges = null;
		this.sectPerimeters = null;
		this.sectSurfs = null;
		this.surfMiddles = null;
		clearSectScalars();
		clearSectColors();
		clearSectHighlights();
		this.highlightSections = null;
	}
	
	public boolean hasFaultSections() {
		return sects != null && !sects.isEmpty();
	}
	
	private void checkHasSections() {
		Preconditions.checkState(hasFaultSections(), "Not supported (no fault sections)");
	}
	
	public void setRegion(Region region) {
		this.region = region;
		this.regionCenter = new Location(0.5*(region.getMinLat()+region.getMaxLat()), 0.5*(region.getMinLon()+region.getMaxLon()));
	}

	public void setPoliticalBoundaryChar(PlotCurveCharacterstics politicalBoundaryChar) {
		this.politicalBoundaryChar = politicalBoundaryChar;
	}
	
	public void setRegionOutlineChar(PlotCurveCharacterstics regionOutlineChar) {
		this.regionOutlineChar = regionOutlineChar;
	}
	
	public void setRegionOutlineChar(PlotCurveCharacterstics regionOutlineChar, boolean plotIfRectangular) {
		this.regionOutlineChar = regionOutlineChar;
		this.plotRectangularRegionOutlines = plotIfRectangular;
	}

	public void setSectOutlineChar(PlotCurveCharacterstics sectOutlineChar) {
		this.sectOutlineChar = sectOutlineChar;
	}

	public void setSectTraceChar(PlotCurveCharacterstics sectTraceChar) {
		this.sectTraceChar = sectTraceChar;
	}
	
	public void setSectPolygonChar(PlotCurveCharacterstics sectPolyChar) {
		this.sectPolyChar = sectPolyChar;
	}

	public void setScalarThickness(float scalarThickness) {
		this.sectScalarThickness = scalarThickness;
	}

	/** Optional per-connection metadata for GeoJSON exports. */
	public void setJumpProperties(Map<Jump, FeatureProperties> properties) {
		this.jumpProperties = properties;
	}

	public void setJumpLineThickness(float jumpLineThickness) {
		this.jumpLineThickness = jumpLineThickness;
	}

	public void setPoliticalBoundaries(XY_DataSet[] politicalBoundaries) {
		this.politicalBoundaries = politicalBoundaries;
	}
	
	public void setLegendVisible(boolean legendVisible) {
		this.legendVisible = legendVisible;
	}
	
	public void setLegendInset(boolean legendInset) {
		if (legendInset)
			this.insetLegendLocation = RectangleAnchor.TOP_RIGHT;
		else
			this.insetLegendLocation = null;
	}
	
	public void setLegendInset(RectangleAnchor insetLegendLocation) {
		this.insetLegendLocation = insetLegendLocation;
	}
	
	public void setSkipNaNs(boolean skipNaNs) {
		this.skipNaNs = skipNaNs;
	}
	
	public void setSectNaNChar(PlotCurveCharacterstics sectNaNChar) {
		this.sectNaNChar = sectNaNChar;
	}
	
	public void setCustomLegendItems(List<String> labels, List<PlotCurveCharacterstics> chars) {
		this.customLegendLabels = labels;
		this.customLegendChars = chars;
	}
	
	public void clearCustomLegendItems() {
		this.customLegendLabels = null;
		this.customLegendChars = null;
	}
	
	public void setCPTLocation(RectangleEdge cptEdge) {
		this.cptEdge = cptEdge;
	}
	
	public void setAnnotations(List<? extends XYAnnotation> anns) {
		this.annotations = new ArrayList<>(anns);
	}
	
	public void addAnnotations(List<? extends XYAnnotation> anns) {
		if (this.annotations == null)
			this.annotations = new ArrayList<>(anns);
		else
			this.annotations.addAll(anns);
	}
	
	public void addAnnotation(XYAnnotation ann) {
		if (this.annotations == null)
			this.annotations = new ArrayList<>();
		this.annotations.add(ann);
	}
	
	public void clearAnnotations() {
		this.annotations = null;
	}
	
	public void setSectHighlights(Collection<FaultSection> highlightSections, PlotCurveCharacterstics highlightTraceChar) {
		this.highlightSections = highlightSections;
		this.highlightTraceChar = highlightTraceChar;
	}
	
	public void clearSectHighlights() {
		this.highlightSections = null;
		this.highlightTraceChar = null;
	}
	
	public void plotInsetRegions(List<? extends Region> regions, PlotCurveCharacterstics outlineChar,
			Color fillColor, double fillOpacity) {
		List<PlotCurveCharacterstics> chars = null;
		if (outlineChar != null) {
			chars = new ArrayList<>(regions.size());
			for (int i=0; i<regions.size(); i++)
				chars.add(outlineChar);
		}
		List<Color> colors = null;
		if (fillColor != null) {
			colors = new ArrayList<>(regions.size());
			for (int i=0; i<regions.size(); i++)
				colors.add(fillColor);
		}
		plotInsetRegions(regions, chars, colors, fillOpacity);
	}
	
	public void plotInsetRegions(List<? extends Region> regions, List<PlotCurveCharacterstics> outlineChars,
			List<Color> fillColors, double fillOpacity) {
		if (regions == null || regions.isEmpty()) {
			clearInsetRegions();
		} else {
			Preconditions.checkState(outlineChars != null || fillColors != null);
			this.insetRegions = regions;
			Preconditions.checkState(outlineChars == null || outlineChars.size() == regions.size());
			this.insetRegionOutlineChars = outlineChars;
			Preconditions.checkState(fillColors == null || fillColors.size() == regions.size());
			this.insetRegionFillColors = fillColors;
			this.insetRegionFillOpacity = fillOpacity;
		}
	}
	
	public void setPlotRegionsAboveFaults(boolean plotRegionsAboveFaults) {
		this.plotRegionsAboveFaults = plotRegionsAboveFaults;
	}
	
	public void clearInsetRegions() {
		this.insetRegions = null;
		this.insetRegionOutlineChars = null;
		this.insetRegionFillColors = null;
		this.insetRegionFillOpacity = Double.NaN;
	}
	
	public void setWritePDFs(boolean writePDFs) {
		this.writePDFs = writePDFs;
	}
	
	public boolean isWritePDFs() {
		return this.writePDFs;
	}
	
	public void setWriteGeoJSON(boolean writeGeoJSON) {
		this.writeGeoJSON = writeGeoJSON;
	}
	
	public boolean isWriteGeoJSON() {
		return this.writeGeoJSON;
	}

	public void setFillSurfaces(boolean fillSurfaces) {
		this.fillSurfaces = fillSurfaces;
	}

	public void setFillVerticalSurfaces(boolean fillVertialSurfaces) {
		this.fillVertialSurfaces = fillVertialSurfaces;
		
		if (fillVertialSurfaces) {
			this.sectUpperEdges = null;
			this.sectPerimeters = null;
		}
	}

	public void setPlotSectsOnTop(boolean plotSectsOnTop) {
		this.plotSectsOnTop = plotSectsOnTop;
	}

	public void setPlotTracesForFilledSurfaces(boolean plotTracesForFilledSurfaces) {
		this.plotTracesForFilledSurfaces = plotTracesForFilledSurfaces;
	}

	/**
	 * Uses the section color for traces drawn over filled surfaces. Disabled by default.
	 * Scalar-colored traces retain the line and symbol styling set by {@link #setSectTraceChar}.
	 *
	 * @param colorTracesForFilledSurfaces whether to use the section color for filled surface traces
	 */
	public void setColorTracesForFilledSurfaces(boolean colorTracesForFilledSurfaces) {
		this.colorTracesForFilledSurfaces = colorTracesForFilledSurfaces;
	}

	public void setPlotOutlinesForFilledSurfaces(boolean plotOutlinesForFilledSurfaces) {
		this.plotOutlinesForFilledSurfaces = plotOutlinesForFilledSurfaces;
	}

	public void setPlotAseisReducedSurfaces(boolean plotAseisReducedSurfaces) {
		this.plotAseisReducedSurfaces = plotAseisReducedSurfaces;
	}
	
	public void setPlotAllSectPolys(boolean plotAllSectPolys) {
		this.plotAllSectPolys = plotAllSectPolys;
	}

	public void setPlotProxySectPolys(boolean plotProxySectPolys) {
		this.plotProxySectPolys = plotProxySectPolys;
	}

	public void setPlotSectPolysOnTop(boolean plotSectPolysOnTop) {
		this.plotSectPolysOnTop = plotSectPolysOnTop;
	}

	public void setReverseSort(boolean reverseSort) { 
		this.reverseSort = reverseSort;
	}
	
	public boolean isReverseSort() {
		return reverseSort;
	}

	public void setSort(boolean sort) { 
		this.sort = sort;
	}
	
	public boolean isSort() {
		return sort;
	}
	
	public void setAbsoluteSort(boolean absoluteSort) {
		this.absoluteSort = absoluteSort;
	}
	
	public void plotSectScalars(double[] scalars, CPT cpt, String label) {
		plotSectScalars(Doubles.asList(scalars), cpt, label);
	}
	
	public void plotSectScalarsByIndex(IntFunction<Double> function, CPT cpt, String label) {
		checkHasSections();
		List<Double> scalars = new ArrayList<>(sects.size());
		for (FaultSection sect : sects)
			scalars.add(function.apply(sect.getSectionId()));
		plotSectScalars(scalars, cpt, label);
	}
	
	public void plotSectScalars(Function<FaultSection, Double> function, CPT cpt, String label) {
		checkHasSections();
		List<Double> scalars = new ArrayList<>(sects.size());
		for (FaultSection sect : sects)
			scalars.add(function.apply(sect));
		plotSectScalars(scalars, cpt, label);
	}
	
	public void plotSectScalars(double[] scalars, double[] sortables, CPT cpt, String label) {
		plotSectScalars(Doubles.asList(scalars), sortables == null ? null : Doubles.asList(sortables), cpt, label);
	}
	
	public void plotSectScalars(List<Double> scalars, CPT cpt, String label) {
		plotSectScalars(scalars, null, cpt, label);
	}
	
	public void plotSectScalars(List<Double> scalars, List<Double> sortables, CPT cpt, String label) {
		checkHasSections();
		Preconditions.checkState(scalars.size() == sects.size());
		Preconditions.checkState(sortables == null || scalars.size() == sortables.size());
		Preconditions.checkNotNull(cpt);
		this.sectScalars = scalars;
		this.sectSortables = sortables;
		this.sectScalarCPT = cpt;
		this.sectScalarLabel = label;
		this.sectColors = null;
	}
	
	public void clearSectScalars() {
		this.sectScalars = null;
		this.sectSortables = null;
		this.sectScalarCPT = null;
		this.sectScalarLabel = null;
	}
	
	public void plotSectColors(List<Color> sectColors) {
		plotSectColors(sectColors, null, null);
	}
	
	public void plotSectColors(List<Color> sectColors, CPT colorsCPT, String colorsLabel) {
		plotSectColors(sectColors, colorsCPT, colorsLabel, null);
	}
	
	public void plotSectColors(List<Color> sectColors, CPT colorsCPT, String colorsLabel,
			List<Double> sectColorComparables) {
		if (sectColors != null) {
			clearSectScalars();
			clearSectChars();
			checkHasSections();
			Preconditions.checkState(sectColors.size() == sects.size());
			if (sectColorComparables != null)
				Preconditions.checkState(sectColorComparables.size() == sects.size());
		}
		this.sectColors = sectColors;
		this.sectColorsCPT = colorsCPT;
		this.sectColorsLabel = colorsLabel;
		this.sectColorComparables = sectColorComparables;
	}
	
	public void plotSectChars(List<PlotCurveCharacterstics> sectChars) {
		plotSectChars(sectChars, null, null);
	}
	
	public void plotSectChars(List<PlotCurveCharacterstics> sectChars, CPT cpt, String label) {
		plotSectChars(sectChars, cpt, label, null);
	}
	
	public void plotSectChars(List<PlotCurveCharacterstics> sectChars, CPT cpt, String label,
			List<Double> sectCharComparables) {
		if (sectChars != null) {
			clearSectScalars();
			clearSectColors();
			checkHasSections();
			Preconditions.checkState(sectChars.size() == sects.size());
			if (sectCharComparables != null)
				Preconditions.checkState(sectCharComparables.size() == sects.size());
		}
		this.sectChars = sectChars;
		this.sectCharsCPT = cpt;
		this.sectCharsLabel = label;
		this.sectCharsComparables = sectCharComparables;
	}
	
	public void clearSectColors() {
		this.sectColors = null;
		this.sectColorsCPT = null;
		this.sectColorsLabel = null;
		this.sectColorComparables = null;
	}
	
	public void clearSectChars() {
		this.sectChars = null;
		this.sectCharsCPT = null;
		this.sectCharsLabel = null;
		this.sectCharsComparables = null;
	}
	
	public void plotJumps(Collection<Jump> jumps, Color color, String label) {
		if (jumpLists == null) {
			jumpLists = new ArrayList<>();
			jumpColors = new ArrayList<>();
			jumpLabels = new ArrayList<>();
		}
		checkHasSections();
		jumpLists.add(jumps);
		jumpColors.add(color);
		jumpLabels.add(label);
	}
	
	public void clearJumps() {
		jumpLists = null;
		jumpColors = null;
		jumpLabels = null;
	}
	
	public void plotJumpScalars(Map<Jump, Double> jumpVals, CPT cpt, String label) {
		checkHasSections();
		List<Jump> jumps = new ArrayList<>();
		List<Double> values = new ArrayList<>();
		for (Jump jump : jumpVals.keySet()) {
			jumps.add(jump);
			values.add(jumpVals.get(jump));
		}
		plotJumpScalars(jumps, values, cpt, label);
	}
	
	public void plotJumpScalars(List<Jump> jumps, List<Double> values, CPT cpt, String label) {
		checkHasSections();
		Preconditions.checkState(jumps.size() == values.size());
		Preconditions.checkNotNull(cpt);
		this.scalarJumps = jumps;
		this.scalarJumpValues = values;
		this.scalarJumpsCPT = cpt;
		this.scalarJumpsLabel = label;
	}
	
	public void clearJumpScalars() {
		this.scalarJumps = null;
		this.scalarJumpValues = null;
		this.scalarJumpsCPT = null;
		this.scalarJumpsLabel = null;
	}
	
	public void plotScatters(List<Location> locs, Color color) {
		clearScatters();
		this.scatterLocs = locs;
		this.scatterColor = color;
	}
	
	public void plotScatters(List<Location> locs, List<PlotCurveCharacterstics> chars) {
		plotScatters(locs, chars, null, null);
	}
	
	public void plotScatters(List<Location> locs, List<PlotCurveCharacterstics> chars, CPT cptForLegend, String label) {
		plotScatters(locs, chars, null, cptForLegend, label);
	}
	
	public void plotScatters(List<Location> locs, List<PlotCurveCharacterstics> chars, PlotSymbol outlineSymbol) {
		plotScatters(locs, chars, outlineSymbol, null, null);
	}
	
	public void plotScatters(List<Location> locs, List<PlotCurveCharacterstics> chars, PlotSymbol outlineSymbol, CPT cptForLegend, String label) {
		clearScatters();
		Preconditions.checkState(locs.size() == chars.size());
		this.scatterLocs = locs;
		this.scatterChars = chars;
		this.scatterOutline = outlineSymbol;
		if (label != null)
			Preconditions.checkState(cptForLegend != null && label != null, "If you specify a label, must also specify a CPT");
		this.scatterScalarLabel = label;
		this.scatterScalarCPT = cptForLegend;
		this.scatterScalarLabel = label;
	}
	
	public void plotScatterScalars(List<Location> locs, List<Double> values, CPT cpt, String label) {
		clearScatters();
		Preconditions.checkState(locs.size() == values.size());
		Preconditions.checkNotNull(cpt);
		this.scatterLocs = locs;
		this.scatterScalars = values;
		this.scatterScalarCPT = cpt;
		this.scatterScalarLabel = label;
	}
	
	public void setScatterProperties(List<FeatureProperties> scatterProps) {
		Preconditions.checkNotNull(scatterLocs);
		Preconditions.checkState(scatterLocs.size() == scatterProps.size());
		this.scatterProps = scatterProps;
	}
	
	public void clearScatters() {
		this.scatterLocs = null;
		this.scatterProps = null;
		this.scatterScalars = null;
		this.scatterChars = null;
		this.scatterScalarCPT = null;
		this.scatterScalarLabel = null;
		this.scatterColor = null;
	}
	
	public void setScatterSymbol(PlotSymbol symbol, float width) {
		setScatterSymbol(symbol, width, null, null);
	}
	
	public void setScatterSymbol(PlotSymbol symbol, float width, PlotSymbol outline, Color outlineColor) {
		this.scatterSymbol = symbol;
		this.scatterSymbolWidth = width;
		this.scatterOutline = outline;
		this.scatterOutlineColor = outlineColor;
	}
	
	public void plotLines(List<LocationList> lines, Color color, float thickness) {
		clearLines();
		Preconditions.checkNotNull(lines);
		Preconditions.checkNotNull(color);
		this.lines = lines;
		this.linesColor = color;
		this.lineThickness = thickness;
	}
	
	public void plotLines(List<LocationList> lines, List<Color> colors, float thickness) {
		clearLines();
		Preconditions.checkNotNull(lines);
		Preconditions.checkNotNull(colors);
		Preconditions.checkState(lines.size() == colors.size());
		this.lines = lines;
		this.lineColors = colors;
		this.lineThickness = thickness;
	}
	
	public void plotLines(List<LocationList> lines, List<PlotCurveCharacterstics> chars) {
		clearLines();
		Preconditions.checkNotNull(lines);
		Preconditions.checkNotNull(chars);
		Preconditions.checkState(lines.size() == chars.size());
		this.lines = lines;
		this.lineChars = chars;
	}
	
	public void clearLines() {
		lines = null;
		lineColors = null;
		linesColor = null;
		lineChars = null;
	}
	
	public void plotArrows(List<LocationList> arrows, double arrowheadLenKM, Color color, float thickness) {
		plotArrows(arrows, arrowheadLenKM, color, thickness, null, thickness);
	}
	
	public void plotArrows(List<LocationList> arrows, double arrowheadLenKM, Color color, float thickness,
			Color headColor, float headThickness) {
		clearArrows();
		Preconditions.checkState(arrowheadLenKM > 0d);
		Preconditions.checkNotNull(arrows);
		Preconditions.checkNotNull(color);
		this.arrows = arrows;
		this.arrowheadLenKM = arrowheadLenKM;
		this.arrowColor = color;
		this.arrowThickness = thickness;
		this.arrowheadColor = headColor;
		this.arrowheadThickness = headThickness;
	}
	
	public void plotArrows(List<LocationList> arrows, double arrowheadLenKM, List<Color> colors, float thickness) {
		plotArrows(arrows, arrowheadLenKM, colors, thickness, null, thickness);
	}
	
	public void plotArrows(List<LocationList> arrows, double arrowheadLenKM, List<Color> colors, float thickness,
			Color headColor, float headThickness) {
		clearArrows();
		Preconditions.checkState(arrowheadLenKM > 0d);
		Preconditions.checkNotNull(arrows);
		Preconditions.checkNotNull(colors);
		Preconditions.checkState(arrows.size() == colors.size());
		this.arrows = arrows;
		this.arrowheadLenKM = arrowheadLenKM;
		this.arrowColors = colors;
		this.arrowThickness = thickness;
		this.arrowheadColor = headColor;
		this.arrowheadThickness = headThickness;
	}
	
	public void setArrowAngle(double arrowAngle) {
		this.arrowAngle = arrowAngle;
	}
	
	public void setFillArrowheads(boolean fillArrowheads) {
		setFillArrowheads(fillArrowheads, null, 0f);
	}
	
	public void setFillArrowheads(boolean fillArrowheads, Color outlineColor, float outlineThickness) {
		this.fillArrowheads = fillArrowheads;
		this.arrowheadOutlineColor = outlineColor;
		this.arrowheadOutlineThickness = outlineThickness;
	}
	
	public void setCloseArrowheads(boolean closeArrowheads) {
		this.closeArrowheads = closeArrowheads;
	}
	
	public void clearArrows() {
		arrows = null;
		arrowColors = null;
		arrowheadColor = null;
		arrowColor = null;
	}
	
	public void plotXYZData(GeoDataSet xyzData, CPT xyzCPT, String xyzLabel) {
		Preconditions.checkNotNull(xyzData);
		Preconditions.checkNotNull(xyzCPT);
		this.xyzData = xyzData;
		this.xyzCPT = xyzCPT;
		this.xyzLabel = xyzLabel;
	}
	
	public void clearXYZData() {
		this.xyzData = null;
		this.xyzCPT = null;
		this.xyzLabel = null;
	}
	
	private RuptureSurface getSectSurface(FaultSection sect) {
		if (sectSurfs == null) {
			checkHasSections();
			List<RuptureSurface> surfs = new ArrayList<>();
			for (FaultSection s : sects)
				surfs.add(s.getFaultSurface(1d, false, plotAseisReducedSurfaces));
			this.sectSurfs = surfs;
		}
		return sectSurfs.get(sectIndexMap.get(sect));
	}
	
	private Location getSectMiddle(FaultSection sect) {
		if (surfMiddles == null) {
			List<Location> middles = new ArrayList<>();
			for (FaultSection s : sects)
				middles.add(GriddedSurfaceUtils.getSurfaceMiddleLoc(getSectSurface(s)));
			this.surfMiddles = middles;
		}
		return surfMiddles.get(sectIndexMap.get(sect));
	}
	
	private LocationList getPerimeter(FaultSection sect) {
		checkInitPerims();
		return sectPerimeters.get(sectIndexMap.get(sect));
	}
	
	private LocationList getUpperEdge(FaultSection sect) {
		checkInitPerims();
		return sectUpperEdges.get(sectIndexMap.get(sect));
	}
	
	private void checkInitPerims() {
		if (sectPerimeters == null) {
			synchronized (this) {
				if (sectPerimeters == null) {
					checkHasSections();
					List<LocationList> upperEdges = new ArrayList<>();
					List<LocationList> perimeters = new ArrayList<>();
					for (FaultSection sect : sects) {
						if (!fillVertialSurfaces && sect.getAveDip() == 90d) {
							// vertical, don't bother with perimeter
							upperEdges.add(sect.getFaultTrace());
							perimeters.add(null);
							continue;
						}
						
						// build our own simple perimeters here that have fewer points (not evenly discretized)
						FaultTrace trace = sect.getFaultTrace();
						
						LocationList upperEdge;
						LocationList lowerEdge;
						
						if (sect.getLowerFaultTrace() == null) {
							upperEdge = new LocationList();
							lowerEdge = new LocationList();
							// project down dip to get the lower trace
							double dipDirDeg = sect.getDipDirection(); // degrees
							double aveDipRad = Math.toRadians(sect.getAveDip()); // radians
							double upperDepth, ddw;
							if (plotAseisReducedSurfaces) {
								upperDepth = sect.getReducedAveUpperDepth();
								ddw = sect.getReducedDownDipWidth();
							} else {
								upperDepth = sect.getOrigAveUpperDepth();
								ddw = sect.getOrigDownDipWidth();
							}
							double horzToBottom = ddw * Math.cos( aveDipRad );
							double vertToBottom = ddw * Math.sin( aveDipRad );
							
							for (Location traceLoc : trace) {
								Location upperLoc = StirlingGriddedSurface.getTopLocation(
										traceLoc, upperDepth, aveDipRad, dipDirDeg);
								upperEdge.add(upperLoc);

								LocationVector dir = new LocationVector(dipDirDeg, horzToBottom, vertToBottom);

								Location lowerLoc = LocationUtils.location(upperLoc, dir);
								lowerEdge.add(lowerLoc);
							}
						} else {
							// we have our own lower trace
							upperEdge = new LocationList();
							upperEdge.addAll(sect.getFaultTrace());
							lowerEdge = new LocationList();
							lowerEdge.addAll(sect.getLowerFaultTrace());
						}
						
						LocationList perimeter = new LocationList();
						perimeter.addAll(upperEdge);
						Collections.reverse(lowerEdge);
						perimeter.addAll(lowerEdge);
						perimeter.add(perimeter.first());
						
						RuptureSurface surf = getSectSurface(sect);
						LocationList discrUpperEdge = surf.getEvenlyDiscritizedUpperEdge();
						if (discrUpperEdge.size() < upperEdge.size())
							upperEdge = discrUpperEdge;
						LocationList discrPerim = surf.getEvenlyDiscritizedPerimeter();
						if (discrPerim.size() < perimeter.size()) {
							if (!discrPerim.first().equals(discrPerim.last()) )
								discrPerim.add(discrPerim.first());
							perimeter = discrPerim;
						}
						upperEdges.add(upperEdge);
						perimeters.add(perimeter);
					}
					this.sectUpperEdges = upperEdges;
					this.sectPerimeters = perimeters;
				}
			}
		}
	}
	
	public static double GEOJSON_DEFAULT_SURF_OPACITY = 0.05d;
	
	protected Feature surfFeature(FaultSection sect, PlotCurveCharacterstics pChar, double opacity) {
		Polygon poly = new Polygon(getPerimeter(sect));
		FeatureProperties props = new FeatureProperties();
		props.set("name", sect.getSectionName());
		props.set("id", sect.getSectionId());
		if (sect.getParentSectionId() >= 0)
			props.set("parentID", sect.getParentSectionId());
		if (pChar.getLineType() != null) {
			props.set(FeatureProperties.STROKE_WIDTH_PROP, pChar.getLineWidth());
			props.set(FeatureProperties.STROKE_COLOR_PROP, pChar.getColor());
		}
		if (pChar.getLineType() == PlotLineType.POLYGON_SOLID)
			props.set(FeatureProperties.FILL_COLOR_PROP, pChar.getColor());
		props.set(FeatureProperties.FILL_OPACITY_PROP, opacity);
		return new Feature(sect.getSectionName(), poly, props);
	}
	
	protected Feature traceFeature(FaultSection sect, PlotCurveCharacterstics pChar) {
		LineString line = new LineString(getUpperEdge(sect));
		FeatureProperties props = new FeatureProperties();
		props.set("name", sect.getSectionName());
		props.set("id", sect.getSectionId());
		if (sect.getParentSectionId() >= 0)
			props.set("parentID", sect.getParentSectionId());
		if (pChar.getLineType() != null) {
			props.set(FeatureProperties.STROKE_WIDTH_PROP, pChar.getLineWidth());
			props.set(FeatureProperties.STROKE_COLOR_PROP, pChar.getColor());
		}
		return new Feature(sect.getSectionName(), line, props);
	}
	
	protected class PlotBuilder {
		protected List<XY_DataSet> funcs;
		protected List<PlotCurveCharacterstics> chars; 
		protected List<Feature> features;
		protected boolean writeGeoJSON;
		protected List<PaintScaleLegend> cptLegend = new ArrayList<>();
		protected boolean hasLegend = false;
		protected PlotPreferences plotPrefs;
		
		public PlotBuilder(PlotPreferences plotPrefs) {
			this.plotPrefs = plotPrefs;
		}

		protected Comparator<ComparablePairing<Double, ?>> buildComparator(CPT cpt) {
			boolean absoluteSort;
			if (GeographicMapMaker.this.absoluteSort != null)
				// use externally set absolute sort
				absoluteSort = GeographicMapMaker.this.absoluteSort;
			else if (cpt != null && cpt.getMinValue() < -0f && cpt.getMaxValue() > 0f
					&& cpt.getMinValue() == -cpt.getMaxValue()
					&& (cpt.getName() == null || (!cpt.getName().toLowerCase().contains("rainbow") && !cpt.getName().toLowerCase().contains("max"))))
				// we're symmetric about zero and not one of the standard rainbows, force absolute centering
				absoluteSort = true;
			else
				absoluteSort = false;
			return new Comparator<ComparablePairing<Double,?>>() {
				
				@Override
				public int compare(ComparablePairing<Double, ?> o1, ComparablePairing<Double, ?> o2) {
					Double d1 = o1.getComparable();
					Double d2 = o2.getComparable();
					if ((d1 == null || Double.isNaN(d1)) && (d2 == null || Double.isNaN(d2))) {
						return 0;
					} else if ((d1 == null || Double.isNaN(d1))) {
						return -1;
					} else if (d2 == null || Double.isNaN(d2)) {
						return 1;
					}
					if (absoluteSort) {
						d1 = Math.abs(d1);
						d2 = Math.abs(d2);
					}
					if (reverseSort)
						return Double.compare(d2, d1);
					return Double.compare(d1, d2);
				}
			};
		}
		
		protected void plotFirst() {
			// do nothing (can be overridden)
		}
		
		protected void plotPoliticalBoundaries() {
			// add political boundaries
			if (politicalBoundaries != null && politicalBoundaryChar != null) {
				for (XY_DataSet xy : politicalBoundaries) {
					funcs.add(xy);
					chars.add(politicalBoundaryChar);
				}
			}
		}
		
		private boolean isFillSurface(FaultSection sect) {
			boolean dipping = sect.getAveDip() < 89;
			if (fillSurfaces != null)
				// explicitly set
				return fillSurfaces && (fillVertialSurfaces || dipping);
			// default behavior: fill if we have subsections down-dip, and this section is one of them and it dips
			// hasSectsDD requires indexDD >= 1, so if all have indexDD=0 this won't trigger,
			// but, it will trigger for sections with indexDD if there also exist sections with indexDD > 1
			return hasSectsDD && sect.getSubSectionIndexDownDip() >= 0 && (fillVertialSurfaces || dipping);
		}
		
		protected void plotRegionOutlines() {
			if (regionOutlineChar != null && (plotRectangularRegionOutlines || !region.isRectangular())) {
				DefaultXY_DataSet outline = new DefaultXY_DataSet();
				for (Location loc : region.getBorder())
					outline.set(loc.getLongitude(), loc.getLatitude());
				outline.set(outline.get(0));
				
				funcs.add(outline);
				chars.add(regionOutlineChar);
			}
			
			if (insetRegions != null) {
				Preconditions.checkState(insetRegionOutlineChars != null || insetRegionFillColors != null);
				
//				PlotCurveCharacterstics regFillChar = null;
//				if (insetRegionFillColor != null) {
//					Color color = insetRegionFillColor;
//					if (insetRegionFillOpacity != 1d)
//						color = new Color(color.getRed(), color.getGreen(), color.getBlue(), (int)(255d*insetRegionFillOpacity + 0.5d));
//					regFillChar = new PlotCurveCharacterstics(PlotLineType.POLYGON_SOLID, 1f, color);
//				}
				
				for (int r=0; r<insetRegions.size(); r++) {
					Region region = insetRegions.get(r);
					
					DefaultXY_DataSet outline = new DefaultXY_DataSet();
					for (Location loc : region.getBorder())
						outline.set(loc.getLongitude(), loc.getLatitude());
					outline.set(outline.get(0)); // close polygon
					
//					funcs.add(outline);
//					charsasdf
					
					PlotCurveCharacterstics insetRegionOutlineChar = insetRegionOutlineChars == null ? null : insetRegionOutlineChars.get(r);
					Color insetRegionFillColor = insetRegionFillColors == null ? null : insetRegionFillColors.get(r);
					PlotCurveCharacterstics insetRegionFillChar = null;
					if (insetRegionFillColor != null) {
						if (insetRegionFillOpacity != 1d)
							insetRegionFillColor = ColorUtils.transparent(insetRegionFillColor, insetRegionFillOpacity);
						insetRegionFillChar = new PlotCurveCharacterstics(PlotLineType.POLYGON_SOLID, 1f, insetRegionFillColor);
					}
					
					if (insetRegionFillChar != null) {
						funcs.add(0, outline);
						chars.add(0, insetRegionFillChar);
					}
					
					if (insetRegionOutlineChar != null) {
						funcs.add(outline);
						chars.add(insetRegionOutlineChar);
					}
					
					if (writeGeoJSON) {
						Feature feature = region.toFeature();
						FeatureProperties props = feature.properties;
						if (region.getName() != null)
							props.set("name", region.getName());
						if (insetRegionOutlineChar != null && insetRegionOutlineChar.getLineType() != null) {
							props.set(FeatureProperties.STROKE_WIDTH_PROP, insetRegionOutlineChar.getLineWidth());
							props.set(FeatureProperties.STROKE_COLOR_PROP, insetRegionOutlineChar.getColor());
						}
						if (insetRegionFillColor != null) {
							props.set(FeatureProperties.FILL_COLOR_PROP, insetRegionFillColor);
							props.set(FeatureProperties.FILL_OPACITY_PROP, insetRegionFillOpacity);
						}
						features.add(feature);
					}
				}
			}
		}
		
		protected void plotBeforeSects() {
			if (!plotRegionsAboveFaults)
				plotRegionOutlines();
		}
		
		protected void plotSects() {
			if (sects == null || sects.isEmpty())
				return;
			int startIndex = funcs.size();
			int startGeoIndex = features == null ? -1 : features.size();
			
			Range xRange = getXRange();
			Range yRange = getYRange();
			Region plotRegion = new Region(new Location(yRange.getLowerBound(), xRange.getLowerBound()), 
					new Location(yRange.getUpperBound(), xRange.getUpperBound()));
			HashSet<FaultSection> plotSects = new HashSet<>();
			for (FaultSection subSect : sects) {
				RuptureSurface surf = getSectSurface(subSect);
				boolean include = false;
				for (Location loc : surf.getEvenlyDiscritizedPerimeter()) {
					if (plotRegion.contains(loc)) {
						include = true;
						break;
					}
				}
				if (include)
					plotSects.add(subSect);
			}
			
			if (!plotSectPolysOnTop)
				plotSectPolys(plotSects);

			// plot section outlines on bottom
			XY_DataSet prevTrace = null;
			XY_DataSet prevNanTrace = null;
			XY_DataSet prevOutline = null;
			List<XY_DataSet> traces = new ArrayList<>();
			Map<Integer, Feature> outlineFeatures = writeGeoJSON ? new HashMap<>() : null;
			for (int s=0; s<sects.size(); s++) {
				FaultSection sect = sects.get(s);
				if (!plotSects.contains(sect)) {
					traces.add(null);
					continue;
				}
				
				XY_DataSet trace = new DefaultXY_DataSet();
				for (Location loc : getUpperEdge(sect))
					trace.set(loc.getLongitude(), loc.getLatitude());
				
				if (traces.isEmpty())
					trace.setName("Fault Sections");
				
				traces.add(trace);
				
				// we'll plot fault traces if we don't have scalar values
				boolean sectsAreColored = sectScalars != null || sectColors != null || sectChars != null;
				boolean doTraces = !sectsAreColored;
				boolean isNaN = false;
				if (sectScalars != null)
					isNaN = Double.isNaN(sectScalars.get(s));
				else if (sectColors != null)
					isNaN = sectColors.get(s) == null;
				else if (sectChars != null)
					isNaN = sectChars.get(s) == null;
				// special cases
				if (!doTraces && (!skipNaNs || sectNaNChar != null))
					// plot the trace anyway if it's NaN
					doTraces = isNaN;
				if (sectsAreColored && plotTracesForFilledSurfaces && isFillSurface(sect)) {
					// Colored traces and custom-sorted traces are handled in the section coloring pass below.
					doTraces = !colorTracesForFilledSurfaces && !isNaN && sectSortables == null
							&& sectColorComparables == null && sectCharsComparables == null;
				}
				
				if (sectOutlineChar != null && (fillVertialSurfaces || sect.getAveDip() != 90d)) {
					XY_DataSet outline = new DefaultXY_DataSet();
					for (Location loc : getPerimeter(sect))
						outline.set(loc.getLongitude(), loc.getLatitude());
					
					boolean reused = false;
					if (prevOutline != null && funcs.get(startIndex) == prevOutline) {
						int matchIndex = -1;
						Point2D myFirst = outline.get(0);
						for (int i=0; i<prevOutline.size(); i++) {
							Point2D pt = prevOutline.get(i);
							if ((float)pt.getX() == (float)myFirst.getX() && (float)pt.getY() == (float)myFirst.getY()) {
								matchIndex = i;
								break;
							}
						}
						if (matchIndex >= 0) {
							reused = true;
							// reuse the existing one
							DefaultXY_DataSet merged = new DefaultXY_DataSet();
							for (int i=0; i<=matchIndex; i++)
								merged.set(prevOutline.get(i));
							for (int i=1; i<outline.size(); i++)
								merged.set(outline.get(i));
							for (int i=matchIndex+1; i<prevOutline.size(); i++)
								merged.set(prevOutline.get(i));
							funcs.set(startIndex, merged);
							prevOutline = merged;
						}
					}
					
					if (!reused) {
						funcs.add(startIndex, outline);
						prevOutline = outline;
						chars.add(startIndex, sectOutlineChar);
						if (doTraces && sectTraceChar == null && s == 0)
							outline.setName("Fault Sections");
					}
					if (writeGeoJSON && !isFillSurface(sect)) {
						Feature feature = surfFeature(sect, sectOutlineChar, GEOJSON_DEFAULT_SURF_OPACITY);
						outlineFeatures.put(sect.getSectionId(), feature);
						features.add(0, feature);
					}
				}
				
				if (doTraces) {
					if (isNaN && sectNaNChar != null) {
						boolean reused = false;
						if (prevNanTrace != null) {
							Point2D prevLast = prevNanTrace.get(prevNanTrace.size()-1);
							Point2D newFirst = trace.get(0);
							if ((float)prevLast.getX() == (float)newFirst.getX() && (float)prevLast.getY() == (float)newFirst.getY()) {
								// reuse
								for (int i=1; i<trace.size(); i++)
									prevNanTrace.set(trace.get(i));
								reused = true;
							}
						}
						if (!reused) {
							funcs.add(trace);
							prevNanTrace = trace;
							chars.add(sectNaNChar);
						}
						if (writeGeoJSON)
							features.add(traceFeature(sect, sectNaNChar));
					} else if (sectTraceChar != null) {
						boolean reused = false;
						if (prevTrace != null) {
							Point2D prevLast = prevTrace.get(prevTrace.size()-1);
							Point2D newFirst = trace.get(0);
							if ((float)prevLast.getX() == (float)newFirst.getX() && (float)prevLast.getY() == (float)newFirst.getY()) {
								// reuse
								for (int i=1; i<trace.size(); i++)
									prevTrace.set(trace.get(i));
								reused = true;
							}
						}
						if (!reused) {
							funcs.add(trace);
							prevTrace = trace;
							chars.add(sectTraceChar);
						}
						if (writeGeoJSON)
							features.add(traceFeature(sect, sectTraceChar));
					}
				}
			}
			
			// plot sect scalars
			if (sectScalars != null) {
				List<Integer> sectOrder = new ArrayList<>(sects.size());
				for (int s=0; s<sects.size(); s++)
					sectOrder.add(s);
				if (sort) {
					// we're sorting
					List<Double> comps = sectSortables == null ? sectScalars : sectSortables;
					sectOrder = ComparablePairing.getSortedData(comps, sectOrder);
//					System.out.println("Sorted sect order: "+sectOrder);
				}
				int fillIndex = -1;
				int fillGeoIndex = -1;
				if (sectSortables == null && ((fillSurfaces != null && fillSurfaces) || hasSectsDD)) {
					if (plotSectsOnTop) {
						// probably wanted these on top as well
						// plot all fills now, traces will still go above
						fillIndex = startIndex;
						fillGeoIndex = startGeoIndex;
					} else {
						// plot all fills at the true bottom
						fillIndex = 0;
						fillGeoIndex = 0;
					}
				}
				for (int s : sectOrder) {
					FaultSection sect = sects.get(s);
					float scalar = sectScalars.get(s).floatValue();
					Color color = sectScalarCPT.getColor(scalar);
					if (!plotSects.contains(sect) || (skipNaNs && Double.isNaN(scalar)))
						continue;
					if (Double.isNaN(scalar) && sectNaNChar != null)
						color = sectNaNChar.getColor();

					if (isFillSurface(sect) && (fillVertialSurfaces || sect.getAveDip() != 90d)) {
						XY_DataSet outline = new DefaultXY_DataSet();
						for (Location loc : getPerimeter(sect))
							outline.set(loc.getLongitude(), loc.getLatitude());

						PlotCurveCharacterstics fillChar = new PlotCurveCharacterstics(PlotLineType.POLYGON_SOLID, 0.5f, color);

						if (sectSortables == null) {
							funcs.add(fillIndex, outline);
							chars.add(fillIndex, fillChar);
						} else {
							// assume already sorted as desired
							funcs.add(outline);
							chars.add(fillChar);
							if (plotOutlinesForFilledSurfaces && sectOutlineChar != null && !Double.isNaN(scalar)) {
								// plot the outline again on top
								funcs.add(outline);
								chars.add(sectOutlineChar);
							}
						}
						if (plotTracesForFilledSurfaces && sectTraceChar != null && !Double.isNaN(scalar)
								&& (colorTracesForFilledSurfaces || sectSortables != null)) {
							PlotCurveCharacterstics traceChar = sectTraceChar;
							if (colorTracesForFilledSurfaces) {
								traceChar = (PlotCurveCharacterstics) sectTraceChar.clone();
								traceChar.setColor(color);
								if (writeGeoJSON)
									features.add(traceFeature(sect, traceChar));
							}
							funcs.add(traces.get(s));
							chars.add(traceChar);
						}
						
						if (writeGeoJSON) {
							double opacity = color.getAlpha() / 255d;
							Feature feature = surfFeature(sect, fillChar, opacity);
							outlineFeatures.put(sect.getSectionId(), feature);
							features.add(0, feature);
						}
					} else {
						XY_DataSet trace = new DefaultXY_DataSet();
						for (Location loc : getUpperEdge(sect))
							trace.set(loc.getLongitude(), loc.getLatitude());
						
						funcs.add(trace);
						PlotCurveCharacterstics scalarChar = new PlotCurveCharacterstics(PlotLineType.SOLID, sectScalarThickness, color);
						chars.add(scalarChar);
						if (writeGeoJSON) {
							Feature feature = traceFeature(sect, scalarChar);
							if (sectScalarLabel != null && Float.isFinite(scalar)) {
								feature.properties.set(sectScalarLabel, scalar);
								// see if we have an outline feature as well
								Feature outlineFeature = outlineFeatures.get(sect.getSectionId());
								if (outlineFeature != null)
									outlineFeature.properties.set(sectScalarLabel, scalar);
							}
							features.add(feature);
						}
					}
				}
				
				if (sectScalarLabel != null && sectScalarCPT != null)
					cptLegend.add(buildCPTLegend(sectScalarCPT, sectScalarLabel, cptEdge, plotPrefs));
			} else if (sectColors != null || sectChars != null) {
				List<? extends Double> comps = null;
				boolean colors;
				if (sectColors != null) {
					Preconditions.checkState(sectColors.size() == sects.size());
					comps = sectColorComparables;
					colors = true;
				} else {
					Preconditions.checkState(sectChars.size() == sects.size());
					comps = sectCharsComparables;
					colors = false;
				}
				List<Integer> sectOrder;
				if (comps != null) {
					Preconditions.checkState(comps.size() == sects.size());
					List<ComparablePairing<Double, Integer>> sortables = new ArrayList<>();
					for (int s=0; s<comps.size(); s++)
						sortables.add(new ComparablePairing<>(comps.get(s), s));
					if (sort)
						Collections.sort(sortables, buildComparator(colors ? sectColorsCPT : sectCharsCPT));
					sectOrder = new ArrayList<>(sects.size());
					for (ComparablePairing<Double, Integer> sort : sortables)
						sectOrder.add(sort.getData());
				} else {
					sectOrder = new ArrayList<>(sects.size());
					for (int s=0; s<sects.size(); s++)
						sectOrder.add(s);
				}
				for (int s : sectOrder) {
					PlotCurveCharacterstics scalarChar;
					Color color;
					if (colors) {
						color = sectColors.get(s);
						if (color == null)
							continue;
						scalarChar = new PlotCurveCharacterstics(PlotLineType.SOLID, sectScalarThickness, color);
					} else {
						scalarChar = sectChars.get(s);
						if (scalarChar == null)
							continue;
						color = scalarChar.getColor();
					}
					FaultSection sect = sects.get(s);
					if (!plotSects.contains(sect))
						continue;

					if (isFillSurface(sect)) {
						XY_DataSet outline = new DefaultXY_DataSet();
						LocationList perimeter = getPerimeter(sect);
						for (Location loc : perimeter)
							outline.set(loc.getLongitude(), loc.getLatitude());

						PlotCurveCharacterstics fillChar = new PlotCurveCharacterstics(PlotLineType.POLYGON_SOLID, 0.5f, color);

						if (comps == null) {
							// put fills on bottom
							funcs.add(startIndex, outline);
							chars.add(startIndex, fillChar);
						} else {
							// assume already sorted as desired
							funcs.add(outline);
							chars.add(fillChar);
							if (plotOutlinesForFilledSurfaces && sectOutlineChar != null) {
								// plot the outline again on top
								funcs.add(outline);
								chars.add(sectOutlineChar);
							}
							if (plotTracesForFilledSurfaces && sectTraceChar != null && !colorTracesForFilledSurfaces) {
								// plot the trace again on top
								funcs.add(traces.get(s));
								chars.add(sectTraceChar);
							}
						}
						if (writeGeoJSON)
							features.add(0, surfFeature(sect, fillChar, color.getAlpha() / 255d));
					}

					XY_DataSet trace = new DefaultXY_DataSet();
					for (Location loc : getUpperEdge(sect))
						trace.set(loc.getLongitude(), loc.getLatitude());
					
					funcs.add(trace);
					chars.add(scalarChar);
					if (writeGeoJSON) {
						Feature feature = traceFeature(sect, scalarChar);
						features.add(feature);
					}
				}
				
				if (colors && sectColorsCPT != null)
					cptLegend.add(buildCPTLegend(sectColorsCPT, sectColorsLabel, cptEdge, plotPrefs));
				if (!colors && sectCharsCPT != null)
					cptLegend.add(buildCPTLegend(sectCharsCPT, sectCharsLabel, cptEdge, plotPrefs));
			}
			
			if (highlightSections != null && highlightTraceChar != null) {
				for (FaultSection hightlight : highlightSections) {
					XY_DataSet trace = new DefaultXY_DataSet();
					for (Location loc : getUpperEdge(hightlight))
						trace.set(loc.getLongitude(), loc.getLatitude());
					funcs.add(trace);
					chars.add(highlightTraceChar);
					if (writeGeoJSON)
						features.add(traceFeature(hightlight, highlightTraceChar));
				}
			}
			
			if (plotSectPolysOnTop)
				plotSectPolys(plotSects);
		}
		
		protected void plotSectPolys(Set<FaultSection> plotSects) {
			if (plotAllSectPolys || plotProxySectPolys) {
				// plot any polygons first
				boolean first = true;
				boolean hasNonProxy = false;
				for (FaultSection sect : sects)
					hasNonProxy = !sect.isProxyFault() && sect.getZonePolygon() != null;
				Region prevPoly = null;
				for (int s=0; s<sects.size(); s++) {
					FaultSection sect = sects.get(s);
					Region poly = sect.getZonePolygon();
					if (!plotSects.contains(sect) || poly == null)
						// outside of the region or no polygon, skip
						continue;
					if (!plotAllSectPolys && !sect.isProxyFault())
						// we're only plotting polys for proxies, and this isn't one, skip
						continue;
					if (prevPoly != null && prevPoly.equals(poly))
						// duplicate (sometimes subsects keep the same parent poly)
						continue;
					prevPoly = poly;
					
					// we need to plot it
					XY_DataSet xy = new DefaultXY_DataSet();
					for (Location loc : poly.getBorder())
						xy.set(loc.lon, loc.lat);
					if (!xy.get(0).equals(xy.get(xy.size()-1)))
						// close it
						xy.set(xy.get(0));
					
					if (first) {
						if (hasNonProxy && plotAllSectPolys)
							xy.setName("Fault Polygons");
						else
							xy.setName("Proxy Fault Polygons");
						first = false;
					}
					
					funcs.add(xy);
					chars.add(sectPolyChar);
					
					if (writeGeoJSON) {
						Feature feature = poly.toFeature();
						FeatureProperties props = feature.properties;
						props.set("name", sect.getSectionName());
						props.set("id", sect.getSectionId());
						if (sect.getParentSectionId() >= 0)
							props.set("parentID", sect.getParentSectionId());
						if (sectPolyChar.getLineType() == PlotLineType.POLYGON_SOLID) {
							props.set(FeatureProperties.STROKE_OPACITY_PROP, 0d);
							Color color = sectPolyChar.getColor();
							if (color.getAlpha() == 255) {
								props.set(FeatureProperties.FILL_COLOR_PROP, color);
							} else {
								double opacity = (double)color.getAlpha()/255d;
								props.set(FeatureProperties.FILL_OPACITY_PROP, opacity);
								props.set(FeatureProperties.FILL_COLOR_PROP, ColorUtils.transparent(color, 255));
							}
						} else if (sectPolyChar.getLineType() != null) {
							props.set(FeatureProperties.FILL_OPACITY_PROP, 0d);
							props.set(FeatureProperties.STROKE_WIDTH_PROP, sectPolyChar.getLineWidth());
							Color color = sectPolyChar.getColor();
							if (color.getAlpha() == 255) {
								props.set(FeatureProperties.STROKE_COLOR_PROP, color);
							} else {
								double opacity = (double)color.getAlpha()/255d;
								props.set(FeatureProperties.STROKE_OPACITY_PROP, opacity);
								props.set(FeatureProperties.STROKE_COLOR_PROP, ColorUtils.transparent(color, 255));
							}
						}
						features.add(feature);
					}
				}
			}
		}
		
		protected void plotAfterSects() {
			if (plotRegionsAboveFaults)
				plotRegionOutlines();
		}
		
		protected void plotJumps() {
			if (jumpLists != null && !jumpLists.isEmpty()) {
				for (int i=0; i<jumpLists.size(); i++) {
					Collection<Jump> jumps = jumpLists.get(i);
					Color color = jumpColors.get(i);
					String label = jumpLabels.get(i);
					hasLegend = hasLegend || (label != null && !label.isEmpty());
					
					PlotCurveCharacterstics jumpChar = new PlotCurveCharacterstics(PlotLineType.SOLID, jumpLineThickness, color);
					boolean first = true;
					for (Jump jump : jumps) {
						Location loc1 = getSectMiddle(jump.fromSection);
						Location loc2 = getSectMiddle(jump.toSection);
						XY_DataSet xy = new DefaultXY_DataSet();
						if (first) {
							first = false;
							if (label != null)
								xy.setName(label);
						}
						xy.set(loc1.getLongitude(), loc1.getLatitude());
						xy.set(loc2.getLongitude(), loc2.getLatitude());
						funcs.add(xy);
						chars.add(jumpChar);
						
						if (writeGeoJSON) {
							LineString line = new LineString(loc1, loc2);
							FeatureProperties props = new FeatureProperties();
							if (jumpProperties != null && jumpProperties.containsKey(jump))
								props.putAll(jumpProperties.get(jump));
							props.set(FeatureProperties.STROKE_WIDTH_PROP, jumpLineThickness);
							props.set(FeatureProperties.STROKE_COLOR_PROP, color);
							if (color.getAlpha() != 255)
								props.set(FeatureProperties.STROKE_OPACITY_PROP, (float)((double)color.getAlpha()/255d));
							props.set("label", label);
							props.set("fromSection", jump.fromSection.getName());
							props.set("toSection", jump.toSection.getName());
							props.set("distance", jump.distance);
							features.add(new Feature(line, props));
						}
					}
				}
			}
			
			// plot jump scalars
			if (scalarJumps != null) {
				List<ComparablePairing<Double, XY_DataSet>> sortables = new ArrayList<>();
				for (int j=0; j<scalarJumps.size(); j++) {
					double scalar = scalarJumpValues.get(j);
					if (skipNaNs && Double.isNaN(scalar))
						continue;
					Jump jump = scalarJumps.get(j);
					Location loc1 = getSectMiddle(jump.fromSection);
					Location loc2 = getSectMiddle(jump.toSection);
					XY_DataSet xy = new DefaultXY_DataSet();
					xy.set(loc1.getLongitude(), loc1.getLatitude());
					xy.set(loc2.getLongitude(), loc2.getLatitude());
					sortables.add(new ComparablePairing<>(scalar, xy));

					if (writeGeoJSON) {
						LineString line = new LineString(loc1, loc2);
						FeatureProperties props = new FeatureProperties();
						if (jumpProperties != null && jumpProperties.containsKey(jump))
							props.putAll(jumpProperties.get(jump));
						props.set(FeatureProperties.STROKE_WIDTH_PROP, jumpLineThickness);
						Color color = scalarJumpsCPT.getColor((float)scalar);
						props.set(FeatureProperties.STROKE_COLOR_PROP, color);
						if (color.getAlpha() != 255)
							props.set(FeatureProperties.STROKE_OPACITY_PROP, (float)((double)color.getAlpha()/255d));
						if (Double.isFinite(scalar) && scalarJumpsLabel != null)
							props.set(scalarJumpsLabel, (float)scalar);
						props.set("fromSection", jump.fromSection.getName());
						props.set("toSection", jump.toSection.getName());
						props.set("distance", jump.distance);
						features.add(new Feature(line, props));
					}
				}
				if (sort)
					Collections.sort(sortables, buildComparator(scalarJumpsCPT));
				for (ComparablePairing<Double, XY_DataSet> val : sortables) {
					float scalar = val.getComparable().floatValue();
					Color color = scalarJumpsCPT.getColor(scalar);

					funcs.add(val.getData());
					chars.add(new PlotCurveCharacterstics(PlotLineType.SOLID, jumpLineThickness, color));
				}

				if (scalarJumpsLabel != null && scalarJumpsCPT != null)
					cptLegend.add(buildCPTLegend(scalarJumpsCPT, scalarJumpsLabel, cptEdge, plotPrefs));
			}
		}
		
		protected void plotScatters() {
			if (scatterLocs == null || scatterLocs.isEmpty())
				return;
			if (scatterScalars != null) {
				XY_DataSet outlines = scatterOutline == null ? null : new DefaultXY_DataSet();
				List<ComparablePairing<Double, XY_DataSet>> sortables = new ArrayList<>();
				for (int j=0; j<scatterLocs.size(); j++) {
					double scalar = scatterScalars.get(j);
					if (skipNaNs && Double.isNaN(scalar))
						continue;
					Location loc = scatterLocs.get(j);
					XY_DataSet xy = new DefaultXY_DataSet();
					xy.set(loc.getLongitude(), loc.getLatitude());
					sortables.add(new ComparablePairing<>(scalar, xy));
					
					if (writeGeoJSON) {
						Color color = scatterScalarCPT.getColor((float)scalar);
						FeatureProperties props = new FeatureProperties();
						if (scatterProps != null) {
							FeatureProperties extProps = scatterProps.get(j);
							if (extProps != null)
								props.putAll(extProps);
						}
						props.set(FeatureProperties.MARKER_COLOR_PROP, color);
						if (scatterSymbolWidth > 8f)
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_LARGE);
						else if (scatterSymbolWidth > 4f)
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_MEDIUM);
						else
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_SMALL);
						features.add(new Feature(new Geometry.Point(loc), props));
					}
					
					if (outlines != null)
						outlines.set(xy.get(0));
				}
				if (sort)
					Collections.sort(sortables, buildComparator(scatterScalarCPT));
				for (ComparablePairing<Double, XY_DataSet> val : sortables) {
					float scalar = val.getComparable().floatValue();
					Color color = scatterScalarCPT.getColor(scalar);
					
					funcs.add(val.getData());
					chars.add(new PlotCurveCharacterstics(scatterSymbol, scatterSymbolWidth, color));
				}
				if (outlines != null ) {
					funcs.add(outlines);
					chars.add(new PlotCurveCharacterstics(scatterOutline, scatterSymbolWidth, scatterOutlineColor));
				}
				
				if (scatterScalarLabel != null && scatterScalarCPT != null)
					cptLegend.add(buildCPTLegend(scatterScalarCPT, scatterScalarLabel, cptEdge, plotPrefs));
			} else if (scatterChars != null) {
				for (int j=0; j<scatterLocs.size(); j++) {
					Location loc = scatterLocs.get(j);
					PlotCurveCharacterstics xyChar = scatterChars.get(j);
					
					XY_DataSet xy = new DefaultXY_DataSet();
					xy.set(loc.getLongitude(), loc.getLatitude());
					
					funcs.add(xy);
					chars.add(xyChar);
					
					if (writeGeoJSON) {
						Color color = xyChar.getColor();
						FeatureProperties props = new FeatureProperties();
						if (scatterProps != null) {
							FeatureProperties extProps = scatterProps.get(j);
							if (extProps != null)
								props.putAll(extProps);
						}
						props.set(FeatureProperties.MARKER_COLOR_PROP, color);
						float width = xyChar.getSymbolWidth();
						if (width > 8f)
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_LARGE);
						else if (width > 4f)
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_MEDIUM);
						else
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_SMALL);
						features.add(new Feature(new Geometry.Point(loc), props));
					}
				}
				
				if (scatterScalarLabel != null && scatterScalarCPT != null)
					cptLegend.add(buildCPTLegend(scatterScalarCPT, scatterScalarLabel, cptEdge, plotPrefs));
			} else {
				XY_DataSet outlines = scatterOutline == null ? null : new DefaultXY_DataSet();
				Preconditions.checkNotNull(scatterColor);
				XY_DataSet xy = new DefaultXY_DataSet();
				LocationList locs = new LocationList();
				for (int j=0; j<scatterLocs.size(); j++) {
					Location loc = scatterLocs.get(j);
					locs.add(loc);
					xy.set(loc.getLongitude(), loc.getLatitude());
					
					if (outlines != null)
						outlines.set(loc.getLongitude(), loc.getLatitude());
					
					if (writeGeoJSON && scatterProps != null) {
						FeatureProperties props = new FeatureProperties();
						if (scatterProps != null) {
							FeatureProperties extProps = scatterProps.get(j);
							if (extProps != null)
								props.putAll(extProps);
						}
						props.set(FeatureProperties.MARKER_COLOR_PROP, scatterColor);
						if (scatterSymbolWidth > 8f)
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_LARGE);
						else if (scatterSymbolWidth > 4f)
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_MEDIUM);
						else
							props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_SMALL);
						features.add(new Feature(new Geometry.Point(loc), props));
					}
				}
				funcs.add(xy);
				chars.add(new PlotCurveCharacterstics(scatterSymbol, scatterSymbolWidth, scatterColor));
				if (outlines != null ) {
					funcs.add(outlines);
					chars.add(new PlotCurveCharacterstics(scatterOutline, scatterSymbolWidth, scatterOutlineColor));
				}
				if (writeGeoJSON && scatterProps == null) {
					FeatureProperties props = new FeatureProperties();
					
					props.set(FeatureProperties.MARKER_COLOR_PROP, scatterColor);
					if (scatterSymbolWidth > 8f)
						props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_LARGE);
					else if (scatterSymbolWidth > 4f)
						props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_MEDIUM);
					else
						props.set(FeatureProperties.MARKER_SIZE_PROP, FeatureProperties.MARKER_SIZE_SMALL);
					features.add(new Feature(new Geometry.MultiPoint(locs), props));
				}
			}
		}
		
		protected void plotLine(LocationList line, Color color, float lineThickness) {
			plotLine(line, new PlotCurveCharacterstics(PlotLineType.SOLID, lineThickness, color));
		}
		
		protected void plotLine(LocationList line, PlotCurveCharacterstics lineChar) {
			plotLines(List.of(line), List.of(lineChar));
		}
		
		protected void plotLines(List<LocationList> lines, List<PlotCurveCharacterstics> lineChars) {
			for (int i=0; i<lines.size(); i++) {
				LocationList line = lines.get(i);
				PlotCurveCharacterstics lineChar = lineChars.size() == 1 ? lineChars.get(0) : lineChars.get(i);
				XY_DataSet xy = new DefaultXY_DataSet();
				for (Location loc : line)
					xy.set(loc.getLongitude(), loc.getLatitude());
				
				funcs.add(xy);
				chars.add(lineChar);
			}
			
			if (writeGeoJSON) {
				if (lines.size() > 1 && lineChars.size() == 1) {
					// bundle them
					PlotCurveCharacterstics lineChar = lineChars.get(0);
					FeatureProperties props = new FeatureProperties();
					float width = lineChar.getLineWidth();
					props.set(FeatureProperties.STROKE_WIDTH_PROP, width);
					props.set(FeatureProperties.STROKE_COLOR_PROP, lineChar.getColor());
					features.add(new Feature(new Geometry.MultiLineString(lines), props));
				} else {
					for (int i=0; i<lines.size(); i++) {
						LocationList line = lines.get(i);
						PlotCurveCharacterstics lineChar = lineChars.get(i);
						FeatureProperties props = new FeatureProperties();
						float width = lineChar.getLineWidth();
						props.set(FeatureProperties.STROKE_WIDTH_PROP, width);
						props.set(FeatureProperties.STROKE_COLOR_PROP, lineChar.getColor());
						features.add(new Feature(new Geometry.LineString(line), props));
					}
				}
			}
		}
		
		protected void plotLines() {
			if (lines == null || lines.isEmpty())
				return;
			if (lineColors != null) {
				for (int j=0; j<lines.size(); j++) {
					LocationList line = lines.get(j);
					Color color = lineColors.get(j);
					
					plotLine(line, color, lineThickness);
				}
			} else if (lineChars != null) {
				for (int j=0; j<lines.size(); j++) {
					LocationList line = lines.get(j);
					PlotCurveCharacterstics xyChar = lineChars.get(j);
					
					plotLine(line, xyChar);
				}
			} else {
				plotLines(lines, List.of(new PlotCurveCharacterstics(PlotLineType.SOLID, lineThickness, linesColor)));
			}
		}
		
		protected void plotArrows() {
			if (arrows == null || arrows.isEmpty())
				return;
			if (arrowColors != null) {
				// multiple colors
				for (int j=0; j<arrows.size(); j++) {
					LocationList arrow = arrows.get(j);
					Color color = arrowColors.get(j);
					PlotCurveCharacterstics xyChar = new PlotCurveCharacterstics(PlotLineType.SOLID, arrowThickness, color);
					
					plotLine(arrow, xyChar);
					Color headColor = arrowheadColor == null ? color : arrowheadColor;
					
					LocationList arrowhead = buildArrowhead(arrow);
					if (fillArrowheads) {
						plotLine(arrowhead, new PlotCurveCharacterstics(PlotLineType.POLYGON_SOLID, 1f, headColor));
						if (arrowheadOutlineColor != null)
							plotLine(arrowhead, new PlotCurveCharacterstics(PlotLineType.SOLID,
									arrowheadOutlineThickness, arrowheadOutlineColor));
					} else {
						plotLine(arrowhead, new PlotCurveCharacterstics(PlotLineType.SOLID, arrowheadThickness, headColor));
					}
				}
			} else {
				// single color
				
				// first plot all of the lines
				plotLines(arrows, List.of(new PlotCurveCharacterstics(PlotLineType.SOLID, arrowThickness, arrowColor)));
				
				// plot all arrowheads
				List<LocationList> arrowheads = new ArrayList<>(arrows.size());
				for (LocationList arrow : arrows)
					arrowheads.add(buildArrowhead(arrow));
				Color headColor = arrowheadColor == null ? arrowColor : arrowheadColor;
				if (fillArrowheads) {
					plotLines(arrowheads, List.of(new PlotCurveCharacterstics(PlotLineType.POLYGON_SOLID, 1f, headColor)));
					if (arrowheadOutlineColor != null)
						plotLines(arrowheads, List.of(new PlotCurveCharacterstics(PlotLineType.SOLID,
								arrowheadOutlineThickness, arrowheadOutlineColor)));
				} else {
					plotLines(arrowheads, List.of(new PlotCurveCharacterstics(PlotLineType.SOLID, arrowheadThickness, headColor)));
				}
			}
		}
		
		protected LocationList buildArrowhead(LocationList arrowLine) {
			Preconditions.checkState(arrowLine.size() > 1);
			Location end = arrowLine.last();
			Location prev = arrowLine.get(arrowLine.size()-2);
			return buildArrowhead(end, LocationUtils.azimuth(prev, end));
		}
		
		protected LocationList buildArrowhead(Location end, double lineAzimuth) {
			if (fillArrowheads) {
				// move end to middle of arrowhead
				double middleDist = 0.5 * arrowheadLenKM * Math.cos(Math.toRadians(arrowAngle));
				end = getLocationWithConstantProjectedDistance(end, lineAzimuth, middleDist);
			}
			Location arrowStart = getLocationWithConstantProjectedDistance(end, lineAzimuth - 180 + arrowAngle, arrowheadLenKM);
			Location arrowEnd = getLocationWithConstantProjectedDistance(end, lineAzimuth + 180 - arrowAngle, arrowheadLenKM);
			if (closeArrowheads || fillArrowheads)
				return LocationList.of(arrowStart, end, arrowEnd, arrowStart);
			return LocationList.of(arrowStart, end, arrowEnd);
		}
		
		protected void plotLast() {
			// do nothing (can be overridden)
		}
		
		public PlotSpec buildPlot(String title) {
			funcs = new ArrayList<>();
			chars = new ArrayList<>();
			
			this.writeGeoJSON = GeographicMapMaker.this.writeGeoJSON && xyzData == null;
			if (writeGeoJSON)
				features = new ArrayList<>();
			
			cptLegend = new ArrayList<>();
			hasLegend = false;
			
			plotFirst();
			
			plotPoliticalBoundaries();
			
			if (!plotSectsOnTop) {
				plotBeforeSects();
				plotSects();
				plotAfterSects();
			}
			
			plotJumps();
			
			plotLines();
			
			plotArrows();
			
			plotScatters();
			
			if (plotSectsOnTop) {
				plotBeforeSects();
				plotSects();
				plotAfterSects();
			}
			
			plotLast();
			
			String xAxisLabel = axisLabels ? "Longitude" : " ";
			String yAxisLabel = axisLabels ? "Latitude" : " ";
			
			PlotSpec spec;
			if (xyzData != null) {
				// XYZ data
				Preconditions.checkNotNull(xyzCPT);
				spec = new XYZPlotSpec(xyzData, funcs, chars, xyzCPT, title, xAxisLabel, yAxisLabel, xyzLabel);
				if (xyzLabel == null)
					((XYZPlotSpec)spec).setCPTVisible(false);
				else
					((XYZPlotSpec)spec).setCPTPosition(cptEdge);
			} else {
				spec = new PlotSpec(funcs, chars, title, xAxisLabel, yAxisLabel);
			}
			
			if (customLegendLabels != null) {
				Preconditions.checkState(customLegendLabels.size() == customLegendChars.size());
				for (int i=0; i<customLegendLabels.size(); i++) {
					hasLegend = true;
					String label = customLegendLabels.get(i);
					PlotCurveCharacterstics pChar = customLegendChars.get(i);
					
					// create this will be off the map, only exists for the legend
					DefaultXY_DataSet xy = new DefaultXY_DataSet();
					xy.set(-1000d, -1000d);
					xy.set(-1001d, -1001d);
					xy.setName(label);
					
					funcs.add(xy);
					chars.add(pChar);
				}
			}
			
			spec.setLegendVisible(legendVisible && hasLegend);
			if (hasLegend) {
				if (insetLegendLocation == null)
					spec.setLegendInset(false);
				else
					spec.setLegendInset(insetLegendLocation);
			}
			
			for (PaintScaleLegend legend : cptLegend)
				spec.addSubtitle(legend);
			
			if (annotations != null)
				spec.setPlotAnnotations(annotations);
			
			return spec;
		}
	}
	
	protected PlotBuilder initPlotBuilder(boolean printSizing) {
		return new PlotBuilder(printSizing ? printPrefs : screenPrefs);
	}
	
	public PlotSpec buildPlot(String title) {
		return buildPlot(title, printSizing);
	}
	
	public PlotSpec buildPlot(String title, boolean printSizing) {
		PlotBuilder builder = initPlotBuilder(printSizing);
		PlotSpec spec = builder.buildPlot(title);
		this.features = builder.features;
		
		return spec;
	}
	
	private double getPlotRegionBuffer() {
		return regionOutlineChar == null ? 0d : 0.05d;
	}
	
	public Range getXRange() {
		double buffer = getPlotRegionBuffer();
		double minLon = region.getMinLon()-buffer;
		double maxLon = region.getMaxLon()+buffer;
		if (xyzData != null && xyzData instanceof GriddedGeoDataSet) {
			GriddedGeoDataSet geoXYZ = (GriddedGeoDataSet)xyzData;
			if (region.equalsRegion(geoXYZ.getRegion())) {
				double spacing = geoXYZ.getRegion().getLonSpacing();
				minLon = Math.min(minLon, geoXYZ.getMinLon()-0.5*spacing);
				maxLon = Math.max(maxLon, geoXYZ.getMaxLon()+0.5*spacing);
			}
		}
		return new Range(minLon, maxLon);
	}
	
	public Range getYRange() {
		double buffer = getPlotRegionBuffer();
		double minLat = region.getMinLat()-buffer;
		double maxLat = region.getMaxLat()+buffer;
		if (xyzData != null && xyzData instanceof GriddedGeoDataSet) {
			GriddedGeoDataSet geoXYZ = (GriddedGeoDataSet)xyzData;
			if (region.equalsRegion(geoXYZ.getRegion())) {
				double spacing = geoXYZ.getRegion().getLatSpacing();
				minLat = Math.min(minLat, geoXYZ.getMinLat()-0.5*spacing);
				maxLat = Math.max(maxLat, geoXYZ.getMaxLat()+0.5*spacing);
			}
		}
		return new Range(minLat, maxLat);
	}
	
	public static PaintScaleLegend buildCPTLegend(CPT cpt, String label, PlotPreferences prefs) {
		return buildCPTLegend(cpt, label, RectangleEdge.BOTTOM, prefs);
	}
	
	public static PaintScaleLegend buildCPTLegend(CPT cpt, String label, RectangleEdge edge, PlotPreferences prefs) {
		double cptLen = cpt.getMaxValue() - cpt.getMinValue();
		double cptTick = cpt.getPreferredTickInterval();
		if (!Double.isFinite(cptTick)) {
			if (cptLen > 5000)
				cptTick = 1000;
			else if (cptLen > 2500)
				cptTick = 500;
			else if (cptLen > 1000)
				cptTick = 250;
			else if (cptLen > 500)
				cptTick = 100;
			else if (cptLen > 100)
				cptTick = 50;
			else if (cptLen > 50)
				cptTick = 10;
			else if (cptLen > 10)
				cptTick = 5;
			else if (cptLen > 5)
				cptTick = 1;
			else if (cptLen > 1)
				cptTick = .5;
			else if (cptLen > .5)
				cptTick = .1;
			else
				cptTick = cptLen / 10d;
		}
		return GraphPanel.getLegendForCPT(cpt, label, prefs, cptTick, edge);
	}
	
	public void setAxisLabelsVisible(boolean axisLabels) {
		this.axisLabels = axisLabels;
	}

	public void setAxisTicksVisible(boolean axisTicks) {
		this.axisTicks = axisTicks;
	}
	
	public Location getLocationWithConstantProjectedDistance(Location fromLoc, double azimuthDeg, double distance) {
		return getLocationWithConstantProjectedDistance(fromLoc, regionCenter, azimuthDeg, distance);
	}
	
	public static Location getLocationWithConstantProjectedDistance(Location fromLoc, Location refCenterLoc, double azimuthDeg, double distance) {
		// calculate the length in the middle of the region so we don't get any distortion with large regions
		Location toLoc = LocationUtils.location(refCenterLoc, Math.toRadians(azimuthDeg), distance);
		// now move to the correct spot
		return new Location(fromLoc.lat - (refCenterLoc.lat - toLoc.lat), fromLoc.lon - (refCenterLoc.lon - toLoc.lon));
	}
	
	public double getRotationAngleCorrectedForAspectRatio(double angleRad) {
		return getRotationAngleCorrectedForAspectRatio(angleRad, regionCenter);
	}
	
	public static double getRotationAngleCorrectedForAspectRatio(double angleRad, Location refCenterLoc) {
		// double correct for aspect ratio effects
		return Math.atan(Math.tan(angleRad) * Math.cos(refCenterLoc.getLatRad()));
	}

	public void plot(File outputDir, String prefix, String title) throws IOException {
		if (printSizing)
			plot(outputDir, prefix, buildPlot(title, true), widthInchesDefault, printDPI);
		else
			plot(outputDir, prefix, buildPlot(title, false), widthPixelsDefault);
	}
	
	public void plot(File outputDir, String prefix, String title, int width) throws IOException {
		plot(outputDir, prefix, buildPlot(title, false), width);
	}
	
	public void plot(File outputDir, String prefix, PlotSpec spec) throws IOException {
		if (printSizing)
			plot(outputDir, prefix, spec, widthInchesDefault, printDPI);
		else
			plot(outputDir, prefix, spec, widthPixelsDefault);
	}
	
	public void plot(File outputDir, String prefix, PlotSpec spec, int width) throws IOException {
		plot(outputDir, prefix, spec, width, null);
	}
	
	public double getAxisTick() {
		return getAxisTick(getXRange(), getYRange());
	}
	
	private double getAxisTick(Range xRange, Range yRange) {
		double maxSpan = Math.max(xRange.getLength(), yRange.getLength());
		double tick;
		if (maxSpan > 20)
			tick = 5d;
		else if (maxSpan > 8)
			tick = 2d;
		else if (maxSpan > 3)
			tick = 1d;
		else if (maxSpan > 1)
			tick = 0.5d;
		else
			tick = 0.2;
		return tick;
	}
	
	public void plot(File outputDir, String prefix, String title, double widthInches, int dpi) throws IOException {
		plot(outputDir, prefix, buildPlot(title, true), widthInches, dpi);
	}
	
	public void plot(File outputDir, String prefix, PlotSpec spec, double widthInches, int dpi) throws IOException {
		plot(outputDir, prefix, spec, widthInches, dpi, null);
	}
	
	private HeadlessGraphPanel buildGraphPanel(PlotSpec spec, PlotPreferences plotPrefs) {
		HeadlessGraphPanel gp = new HeadlessGraphPanel(plotPrefs);
		
		Range xRange = getXRange();
		Range yRange = getYRange();
		
		gp.drawGraphPanel(spec, false, false, xRange, yRange);
		if (axisTicks) {
			double tick = getAxisTick(xRange, yRange);
			PlotUtils.setXTick(gp, tick);
			PlotUtils.setYTick(gp, tick);
		} else {
			gp.getPlot().setDomainGridlinesVisible(false);
			gp.getPlot().setRangeGridlinesVisible(false);
			gp.getXAxis().setTickLabelsVisible(false);
			gp.getXAxis().setTickMarksVisible(false);
			gp.getXAxis().setMinorTickMarksVisible(false);
			gp.getYAxis().setTickLabelsVisible(false);
			gp.getYAxis().setTickMarksVisible(false);
			gp.getYAxis().setMinorTickMarksVisible(false);
		}
		return gp;
	}
	
	public void setDefaultPlotWidthPixels(int width) {
		this.printSizing = false;
		this.widthPixelsDefault = width;
	}
	
	public void setDefaultPlotWidthInches(double width) {
		this.printSizing = true;
		this.widthInchesDefault = width;
	}
	
	public void setDefaultPrintDPI(int printDPI) {
		this.printDPI = printDPI;
	}
	
	public void setPrintSizingDefault(boolean printSizing) {
		this.printSizing = printSizing;
	}
	
	public void setPrintPlotPrefs(PlotPreferences printPrefs) {
		this.printPrefs = printPrefs;
	}
	
	public PlotPreferences getPrintPlotPrefs() {
		return printPrefs;
	}
	
	public void setScreenPlotPrefs(PlotPreferences screenPrefs) {
		this.screenPrefs = screenPrefs;
	}
	
	public PlotPreferences getScreenPlotPrefs() {
		return screenPrefs;
	}
	
	public void plot(File outputDir, String prefix, PlotSpec spec, int width, Consumer<? super HeadlessGraphPanel> customizer)
			throws IOException {
		HeadlessGraphPanel gp = buildGraphPanel(spec, screenPrefs);
		
		if (customizer != null)
			customizer.accept(gp);
		
		PlotUtils.writePlots(outputDir, prefix, gp, width, true, true, writePDFs, false);
		
		if (writeGeoJSON && features != null && !features.isEmpty() && !(spec instanceof XYZPlotSpec)) {
			FeatureCollection features = new FeatureCollection(this.features);
			FeatureCollection.write(features, new File(outputDir, prefix+".geojson"));
		}
	}
	
	public void plot(File outputDir, String prefix, PlotSpec spec, double widthInches, int dpi,
			Consumer<? super HeadlessGraphPanel> customizer)
			throws IOException {
		HeadlessGraphPanel gp = buildGraphPanel(spec, printPrefs);
		
		if (customizer != null)
			customizer.accept(gp);
		
		PlotUtils.writePrintPlots(outputDir, prefix, gp, widthInches, true, dpi, true, writePDFs, false);
		
		if (writeGeoJSON && features != null && !features.isEmpty() && !(spec instanceof XYZPlotSpec)) {
			FeatureCollection features = new FeatureCollection(this.features);
			FeatureCollection.write(features, new File(outputDir, prefix+".geojson"));
		}
	}
	
	public static String getGeoJSONViewerLink(String url) {
		String ret = "http://geojson.io/#data=data:text/x-url,";
		try {
			ret += URLEncoder.encode(url, "UTF-8")
			        .replaceAll("\\+", "%20")
			        .replaceAll("\\%21", "!")
			        .replaceAll("\\%27", "'")
			        .replaceAll("\\%28", "(")
			        .replaceAll("\\%29", ")")
			        .replaceAll("\\%7E", "~");
		} catch (UnsupportedEncodingException e) {
			throw ExceptionUtils.asRuntimeException(e);
		}
		return ret;
	}
	
	public static String getGeoJSONViewerRelativeLink(String linkText, String relLink) {
		String script = "<script>var a = document.createElement('a'); a.appendChild(document.createTextNode('"+linkText+"'));"
				+ "a.href = 'http://geojson.io/#data=data:text/x-url,'+encodeURIComponent("
				+ "new URL('"+relLink+"', document.baseURI).href); "
				+ "document.scripts[ document.scripts.length - 1 ].parentNode.appendChild( a );</script>";
		return script;
	}

}
