package org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.apache.commons.math3.stat.StatUtils;
import org.opensha.commons.data.function.EvenlyDiscretizedFunc;
import org.opensha.commons.logicTree.Affects;
import org.opensha.commons.logicTree.DoesNotAffect;
import org.opensha.commons.logicTree.LogicTreeLevel;
import org.opensha.commons.logicTree.LogicTreeLevel.DataBackedLevel;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.commons.util.json.DoubleRangeAdapter;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemRupSet;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemSolution;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceList;
import org.opensha.sha.earthquake.faultSysSolution.modules.GridSourceProvider;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_RegionLoader.NSHM27_SeismicityRegions;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.util.NSHM27_SeismicityDataFiles;
import org.opensha.sha.magdist.GutenbergRichterMagFreqDist;
import org.opensha.sha.magdist.IncrementalMagFreqDist;

import com.google.common.base.Preconditions;
import com.google.common.collect.Range;
import com.google.common.primitives.Doubles;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

public interface NSHM27_VolcanicSeisRateModel extends LogicTreeNode.FixedWeightNode {
	
	public static double M_MIN = 5.05d;
	public static double M_MAX = 5.45d;
	public static double GR_B = 0d;
	
	public static double[] loadRates(NSHM27_SeismicityRegions seisReg) throws IOException {
		return loadRates(NSHM27_SeismicityDataFiles.locateVolcanicRates(seisReg));
	}
	
	private static double[] loadRates(File file) throws IOException {
		try (InputStream is = new FileInputStream(file)) {
			Preconditions.checkNotNull(is, "Could not locate rates resource: %s", file.getAbsolutePath());
			
			BufferedReader bRead = new BufferedReader(new InputStreamReader(is));
			
			String line = null;
			ArrayList<Double> rates = new ArrayList<>();
			while ((line = bRead.readLine()) != null) {
				if (line.isBlank())
					continue;
				try {
					double rate = Double.parseDouble(line);
					rates.add(rate);
				} catch (NumberFormatException e) {
					if (!rates.isEmpty())
						// don't fail on header, but fail if error encountered later
						throw e;
				}
			}
			return Doubles.toArray(rates);
		}
	}
	
	public double getRate(NSHM27_SeismicityRegions region);
	
	public default IncrementalMagFreqDist build(NSHM27_SeismicityRegions region, EvenlyDiscretizedFunc refMFD) {
		Preconditions.checkState(refMFD.hasX(M_MIN), "RefMFD doesn't have bin exactly at x=%s", M_MIN);
		Preconditions.checkState(refMFD.hasX(M_MAX), "RefMFD doesn't have bin exactly at x=%s", M_MAX);
		double rate = getRate(region);
		GutenbergRichterMagFreqDist gr = new GutenbergRichterMagFreqDist(refMFD.getMinX(), refMFD.getMaxX(), refMFD.size());
		gr.setAllButTotMoRate(M_MIN, M_MAX, rate, GR_B);
		
		return gr;
	}
	
	@DoesNotAffect(FaultSystemRupSet.SECTS_FILE_NAME)
	@DoesNotAffect(FaultSystemRupSet.RUP_SECTS_FILE_NAME)
	@DoesNotAffect(FaultSystemRupSet.RUP_PROPS_FILE_NAME)
	@DoesNotAffect(FaultSystemSolution.RATES_FILE_NAME)
	@DoesNotAffect(GridSourceProvider.ARCHIVE_GRID_REGION_FILE_NAME)
	@DoesNotAffect(GridSourceList.ARCHIVE_GRID_LOCS_FILE_NAME)
	@Affects(GridSourceList.ARCHIVE_GRID_SOURCES_FILE_NAME)
	public enum Branches implements NSHM27_VolcanicSeisRateModel {
		LOW("Lower seismicity bound (p2.5)", "Low", 0.13d) {
			@Override
			public double getRate(double[] rates) {
				return StatUtils.percentile(rates, 2.5);
			}
		},
		PREFFERRED("Preffered seismicity rate", "Preferred", 0.74d) {
			@Override
			public double getRate(double[] rates) {
				return StatUtils.mean(rates);
			}
		},
		HIGH("Upper seismicity bound (p97.5)", "High", 0.13d) {
			@Override
			public double getRate(double[] rates) {
				return StatUtils.percentile(rates, 97.5);
			}
		};
		
		private String name;
		private String shortName;
		private double weight;

		private Branches(String name, String shortName, double weight) {
			this.name = name;
			this.shortName = shortName;
			this.weight = weight;
			
		}

		@Override
		public String getFilePrefix() {
			return name();
		}

		@Override
		public String getShortName() {
			return shortName;
		}

		@Override
		public String getName() {
			return name;
		}

		@Override
		public double getNodeWeight() {
			return weight;
		}
		
		public double getRate(NSHM27_SeismicityRegions region) {
			try {
				return getRate(loadRates(region));
			} catch (IOException e) {
				throw ExceptionUtils.asRuntimeException(e);
			}
		}
		
		public abstract double getRate(double[] rates);
		
	}
	
	@DoesNotAffect(FaultSystemRupSet.SECTS_FILE_NAME)
	@DoesNotAffect(FaultSystemRupSet.RUP_SECTS_FILE_NAME)
	@DoesNotAffect(FaultSystemRupSet.RUP_PROPS_FILE_NAME)
	@DoesNotAffect(FaultSystemSolution.RATES_FILE_NAME)
	@DoesNotAffect(GridSourceProvider.ARCHIVE_GRID_REGION_FILE_NAME)
	@DoesNotAffect(GridSourceList.ARCHIVE_GRID_LOCS_FILE_NAME)
	@Affects(GridSourceList.ARCHIVE_GRID_SOURCES_FILE_NAME)
	public static class Sample implements NSHM27_VolcanicSeisRateModel, ValuedLogicTreeNode<Double>  {
		
		private NSHM27_SeismicityRegions seisReg;
		private double rate;
		private double weight;
		private String name;
		private String shortName;
		private String prefix;

		public Sample(NSHM27_SeismicityRegions seisReg, double rate, double weight, String name, String shortName, String prefix) {
			this.seisReg = seisReg;
			init(rate, Double.class, weight, name, shortName, prefix);
		}
		
		public void init(Double value, Class<? extends Double> valueClass, double weight, String name, String shortName,
				String filePrefix) {
			this.rate = value;
			this.weight = weight;
			this.name = name;
			this.shortName = shortName;
			this.prefix = filePrefix;
		}

		@Override
		public Double getValue() {
			return getRate();
		}

		@Override
		public Class<? extends Double> getValueType() {
			return Double.class;
		}

		@Override
		public double getNodeWeight() {
			return weight;
		}

		@Override
		public String getFilePrefix() {
			return prefix;
		}

		@Override
		public String getShortName() {
			return shortName;
		}

		@Override
		public String getName() {
			return name;
		}

		public double getRate() {
			return rate;
		}

		@Override
		public double getRate(NSHM27_SeismicityRegions region) {
			Preconditions.checkState(this.seisReg == null || this.seisReg == region);
			return rate;
		}
		
	}
	
	public static class Samples extends LogicTreeLevel.AbstractRandomlySampledLevel<Double, Sample>
	implements LogicTreeLevel.BinnableLevel<Double, Sample, BinnedSamplesLevel>,
	LogicTreeLevel.FractileSamplingLevel<Double, Sample> {
		
		private NSHM27_SeismicityRegions seisReg;
		private double[] rateSamples;
		
		@SuppressWarnings("unused") // deserialization
		private Samples(String name, String shortName) {
			super(name, shortName);
		}

		public Samples(NSHM27_SeismicityRegions seisReg) {
			super("Volcanic seismicity rate model samples", "VolcanicRateSamples", "Sample ", "Sample", "Sample");
			this.seisReg = seisReg;
		}
		
		private double getValueAtFractile(double fractile) {
			if (rateSamples == null) {
				synchronized (this) {
					if (rateSamples == null) {
						try {
							rateSamples = loadRates(seisReg);
						} catch (IOException e) {
							throw ExceptionUtils.asRuntimeException(e);
						}
					}
				}
			}
			return StatUtils.percentile(rateSamples, fractile*100d);
		}

		@Override
		public Sample build(Double value, double weight, String name, String shortName,
				String filePrefix) {
			return new Sample(seisReg, getValueAtFractile(value), weight, name, shortName, filePrefix);
		}

		@Override
		public Class<? extends Sample> getType() {
			return Sample.class;
		}

		@Override
		public JsonObject toJsonObject() {
			JsonObject json = super.toJsonObject();
			
			if (seisReg != null)
				json.add("seisReg", new JsonPrimitive(seisReg.name()));
			
			return json;
		}

		@Override
		public void initFromJsonObject(JsonObject jsonObj) {
			if (jsonObj.has("seisReg"))
				seisReg = NSHM27_SeismicityRegions.valueOf(jsonObj.get("seisReg").getAsString());
			super.initFromJsonObject(jsonObj);
		}

		@Override
		public double getFractile(Double value) {
			return value;
		}
		
		@Override
		public BinnedSamplesLevel toBinnedLevel() {
			return toBinnedLevel(3);
		}

		@Override
		public BinnedSamplesLevel toBinnedLevel(int numBins) {
			Preconditions.checkState(numBins > 0);
			List<Double> binEdges = new ArrayList<>(numBins+1);
			List<String> names = new ArrayList<>(numBins);
			List<String> shortNames = new ArrayList<>(numBins);
			
			DecimalFormat pDF = new DecimalFormat("0%");
			
			double probEach = 1d/(double)numBins;
			binEdges.add(0d);
			List<BinnedSamplesNode> binNodes = new ArrayList<>();
			for (int i=0; i<numBins; i++) {
				double startP = binEdges.get(i);
				double endP;
				if (i == numBins-1) {
					// last
					endP = 1d;
				} else {
					// intermediate
					endP = startP + probEach;
				}
				
				binEdges.add(endP);
				
				String binStr = pDF.format(startP)+"-"+pDF.format(endP);
				
				String name, shortName;
				Range<Double> range;
				if (numBins == 1 || numBins > 3) {
					name = binStr;
					shortName = binStr;
					range = Range.closed(0d, 1d);
				} else if (i == 0) {
					shortName = "Low";
					name = shortName+": "+binStr;
					range = Range.closedOpen(startP, endP);
				} else if (i == numBins-1) {
					shortName = "High";
					name = shortName+": "+binStr;
					range = Range.closed(startP, endP);
				} else {
					shortName = "Middle";
					name = shortName+": "+binStr;
					range = Range.closedOpen(startP, endP);
				}
				names.add(name);
				shortNames.add(binStr);
				
				startP = endP;
				
				binNodes.add(new BinnedSamplesNode(name, shortName, "Bin"+i, probEach, range));
			}
			return new BinnedSamplesLevel(this, binNodes);
		}

		@Override
		public Class<? extends Double> getValueType() {
			return Double.class;
		}

		@Override
		protected void doBuild(double[] unitSamples, double weightEach) {
			List<Double> samples = new ArrayList<>(unitSamples.length);
			for (double p : unitSamples)
				samples.add(p);
			setValues(samples, weightEach);
		}
		
	}
	
	public static class BinnedSamplesLevel extends DataBackedLevel<BinnedSamplesNode>
	implements LogicTreeLevel.BinnedLevel<Double, BinnedSamplesNode>{
		
		private List<BinnedSamplesNode> nodes;
		
		@SuppressWarnings("unused") // deserialization
		private BinnedSamplesLevel() {}

		BinnedSamplesLevel(Samples samplesLevel, List<BinnedSamplesNode> nodes) {
			super(samplesLevel.getName(), samplesLevel.getShortName());
			this.nodes = nodes;
			setAffected(samplesLevel.getAffected(), samplesLevel.getNotAffected(), false);
		}

		@Override
		public Class<? extends BinnedSamplesNode> getType() {
			return BinnedSamplesNode.class;
		}

		@Override
		public List<? extends BinnedSamplesNode> getNodes() {
			return nodes;
		}

		@Override
		public boolean isMember(LogicTreeNode node) {
			return nodes.contains(node);
		}

		@Override
		public BinnedSamplesNode getBin(Double value) {
			for (BinnedSamplesNode node : nodes)
				if (node.isMember(value))
					return node;
			return null;
		}

		@Override
		public JsonObject toJsonObject() {
			JsonObject json = new JsonObject();
			
			JsonArray binsArray = new JsonArray();
			
			DoubleRangeAdapter rangeAdapter = new DoubleRangeAdapter();
			
			for (BinnedSamplesNode node : nodes) {
				JsonObject binObj = new JsonObject();

				binObj.add("range", rangeAdapter.toJsonTree(node.fractileRange));
				binObj.add("name", new JsonPrimitive(node.getName()));
				binObj.add("shortName", new JsonPrimitive(node.getShortName()));
				binObj.add("filePrefix", new JsonPrimitive(node.getFilePrefix()));
				binObj.add("weight", new JsonPrimitive(node.getNodeWeight()));
				
				binsArray.add(binObj);
			}
			
			json.add("bins", binsArray);
			return json;
			
		}

		@Override
		public void initFromJsonObject(JsonObject jsonObj) {
			JsonArray bins = jsonObj.getAsJsonArray("bins");
			
			DoubleRangeAdapter rangeAdapter = new DoubleRangeAdapter();
			
			nodes = new ArrayList<>(bins.size());
			for (int i=0; i<bins.size(); i++) {
				JsonObject binObj = bins.get(i).getAsJsonObject();
				Range<Double> range = rangeAdapter.fromJsonTree(binObj.get("range"));
				String name = binObj.get("name").getAsString();
				String shortName = binObj.get("shortName").getAsString();
				String filePrefix = binObj.get("filePrefix").getAsString();
				double weight = binObj.get("weight").getAsDouble();
				nodes.add(new BinnedSamplesNode(name, shortName, filePrefix, weight, range));
			}
		}
		
	}
	
	public static class BinnedSamplesNode implements LogicTreeNode.FixedWeightNode {
		
		private String name;
		private String shortName;
		private String filePrefix;
		private double weight;
		private Range<Double> fractileRange;

		public BinnedSamplesNode(String name, String shortName, String filePrefix, double weight,
				Range<Double> fractileRange) {
			this.name = name;
			this.shortName = shortName;
			this.filePrefix = filePrefix;
			this.weight = weight;
			this.fractileRange = fractileRange;
		}

		@Override
		public String getShortName() {
			return shortName;
		}

		@Override
		public String getName() {
			return name;
		}

		@Override
		public double getNodeWeight() {
			return weight;
		}

		@Override
		public String getFilePrefix() {
			return filePrefix;
		}
		
		public boolean isMember(Double fractile) {
			return fractileRange.contains(fractile);
		}
		
	}

}
