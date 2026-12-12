package org.opensha.sha.earthquake.rupForecastImpl.nshm27.util;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.Options;
import org.opensha.commons.data.sampling.DimensionSubsetPointSet;
import org.opensha.commons.data.sampling.DimensionedPointSet;
import org.opensha.commons.data.sampling.PointSet;
import org.opensha.commons.data.sampling.SamplingDimension;
import org.opensha.commons.geo.GriddedRegion;
import org.opensha.commons.geo.json.Feature;
import org.opensha.commons.logicTree.AffectsNone;
import org.opensha.commons.logicTree.LogicTree;
import org.opensha.commons.logicTree.LogicTreeBranch;
import org.opensha.commons.logicTree.LogicTreeLevel;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.commons.logicTree.sampling.LogicTreePointSetMapper;
import org.opensha.commons.logicTree.sampling.SamplingMethod;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemSolution;
import org.opensha.sha.earthquake.faultSysSolution.modules.SolutionLogicTree;
import org.opensha.sha.earthquake.faultSysSolution.mpj.HPCConfig;
import org.opensha.sha.earthquake.faultSysSolution.mpj.HazardConfig;
import org.opensha.sha.earthquake.faultSysSolution.mpj.MPJ_LogicTreeHazardScriptWriter;
import org.opensha.sha.earthquake.faultSysSolution.mpj.RunConfig;
import org.opensha.sha.earthquake.faultSysSolution.util.FaultSysTools;
import org.opensha.sha.earthquake.param.IncludeBackgroundOption;
import org.opensha.sha.imr.AttenRelRef;
import org.opensha.sha.imr.AttenRelSupplier;
import org.opensha.sha.imr.logicTree.ScalarIMRsLogicTreeNode;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Preconditions;

/**
 * Sets up GMC hazard jobs from a sampled NSHM27 ERF. The source logic_tree.json must retain the original branch
 * order and the point set with reserved dimensions. We assign unused columns in stored order, using one column
 * per GMC level. Both jobs use row i of the same GMC sample for branch i. The full job assumes the source solution
 * archive on the cluster contains the original ERF branches and any gridded sources needed by the calculation.
 */
public class NSHM27_GMC_HazardScriptWriter {

	private static final String AVERAGED_INPUT = "branch_averaged_erf.zip";

	private static Options buildOptions() {
		Options options = new Options();
		options.addOption(FaultSysTools.helpOption());
		HPCConfig.addOptions(options);
		HazardConfig.addOptions(options);
		options.addRequiredOption(null, "source-dir", true, "Local ERF run directory with the original logic_tree.json.");
		options.addOption(null, "remote-source-dir", true,
				"ERF run directory on the cluster. Defaults to <remote-dir>/<source-dir name>.");
		options.addOption(null, "erf-archive", true,
				"Full solution logic-tree archive on the cluster, relative to the remote source directory or absolute."
						+ " Defaults to results.zip.");
		options.addOption(null, "branch-averaged-solution", true,
				"Local branch-averaged solution, relative to the source directory or absolute."
						+ " Defaults to results_branch_averaged.zip.");
		options.addOption(null, "gmc-only", false, "Write the GMC-only job using the branch-averaged ERF.");
		options.addOption(null, "erf-gmc", false, "Write the full ERF+GMC job. With neither flag, write both.");
		return options;
	}

	public static void main(String[] args) throws IOException {
		if (args.length == 0) {
			System.err.println("No arguments supplied, using the Eclipse example. Use --help to list the options.");
			String localDir = "/home/kevin/OpenSHA/fss_inversions";
			args = new String[] {
					"--source-dir", localDir + "/2026_12_10-nshm27-AMSAM-2048samples-sobol_scrambled",
					"--local-dir", localDir,
					"--hpc-site", HPCConfig.HPCSite.USC_CARC_FMPJ.name(),
					"--remote-dir", "/project2/scec_608/kmilner/fss_inversions",
					"--nodes", "36",
					"--job-time-hours", "10",
					"--write-hazard-curves"
			};
		}

		CommandLine cmd = FaultSysTools.parseOptions(buildOptions(), args, NSHM27_GMC_HazardScriptWriter.class);
		boolean writeBoth = !cmd.hasOption("gmc-only") && !cmd.hasOption("erf-gmc");
		boolean writeGMCOnly = writeBoth || cmd.hasOption("gmc-only");
		boolean writeFull = writeBoth || cmd.hasOption("erf-gmc");
		File sourceDir = new File(cmd.getOptionValue("source-dir")).getCanonicalFile();
		Preconditions.checkArgument(sourceDir.isDirectory(), "Missing ERF source directory: %s", sourceDir);
		HPCConfig hpc = HPCConfig.builder(cmd).build();
		Preconditions.checkArgument(!cmd.hasOption("gmpe") && !cmd.hasOption("trt-gmpe"),
				"GMMs are supplied by the GMC logic-tree levels");
		Preconditions.checkArgument(!cmd.hasOption("hazard-time-same-as-inversion"),
				"Use --job-time-hours or --hazard-minutes-per-branch for hazard-only jobs");

		LogicTree<?> erf = LogicTree.read(new File(sourceDir, "logic_tree.json"));
		LogicTreePointSetMapper<LogicTreeNode> mapper = new LogicTreePointSetMapper<>(buildGMCLevels());
		int[] columns = reservedColumns(erf, mapper.dimensions());
		PointSet gmcPoints = mapper.decorate(new DimensionSubsetPointSet(erf.getSamplingPointSet(), columns));
		LogicTree<LogicTreeNode> gmc = mapper.map(gmcPoints);
		copySamplingParameters(erf, gmc);
		gmc.setSamplingPointSet(gmcPoints);
		for (int i = 0; i < gmc.size(); i++)
			// Several sampled rows can select the same categorical combination.
			gmc.getBranch(i).setCustomFileName("gmc_" + i);
		System.out.println("Mapped " + gmc.size() + " GMC rows from stored columns " + Arrays.toString(columns));
		System.err.println("GMC stub: the placeholder level uses the temporary NSHM27 GMMs for every row.");

		HazardConfig.Builder hazardBuilder = HazardConfig.builder().backgroundOption(IncludeBackgroundOption.INCLUDE)
				.sigmaTruncation(3d);
		for (var entry : PlaceholderGMC.TEMPORARY.getSuppliers().entrySet())
			hazardBuilder.gmpe(entry.getKey(), (AttenRelRef)entry.getValue());
		File regionFile = new File(sourceDir, "gridded_region.geojson");
		if (regionFile.isFile() && !cmd.hasOption("hazard-gridded-region") && !cmd.hasOption("hazard-grid-spacing"))
			hazardBuilder.region(GriddedRegion.fromFeature(Feature.read(regionFile)));
		HazardConfig hazard = hazardBuilder.forCMD(cmd).build();
		File sites = new File(sourceDir, "hazard_sites.csv");
		if (!sites.isFile())
			sites = null;

		MPJ_LogicTreeHazardScriptWriter writer = new MPJ_LogicTreeHazardScriptWriter();
		if (writeGMCOnly) {
			RunConfig run = RunConfig.builder().directoryName(sourceDir.getName() + "-gmc-only").build();
			File localDir = new File(hpc.localMainDir(), run.buildDirectoryName());
			File averageFile = resolveFile(sourceDir,
					cmd.getOptionValue("branch-averaged-solution", "results_branch_averaged.zip"));
			writeAveragedInput(averageFile, new File(localDir, AVERAGED_INPUT), gmc, hazard.backgroundOption());
			writer.writeScripts(run, hpc, hazard, "$DIR/" + AVERAGED_INPUT, gmc, null, sites);
			System.out.println("Wrote GMC-only setup to " + localDir);
		}
		if (writeFull) {
			RunConfig run = RunConfig.builder().directoryName(sourceDir.getName() + "-erf-gmc").build();
			File remoteSource = new File(cmd.getOptionValue("remote-source-dir",
					new File(hpc.remoteMainDir(), sourceDir.getName()).getAbsolutePath()));
			File remoteArchive = resolveFile(remoteSource, cmd.getOptionValue("erf-archive", "results.zip"));
			LogicTree<LogicTreeNode> full = combine(erf, gmc, columns);
			LogicTree<LogicTreeNode> analysis = LogicTree.unrollTRTs(full);
			LogicTree<LogicTreeNode> binned = LogicTree.applyBinning(analysis == null ? full : analysis);
			if (binned != null)
				analysis = binned;
			String inputPath = "'" + remoteArchive.getAbsolutePath().replace("'", "'\"'\"'") + "'";
			File localDir = writer.writeScripts(run, hpc, hazard, inputPath, full, analysis, sites);
			System.out.println("Wrote full ERF+GMC setup to " + localDir);
		}
	}

	private static File resolveFile(File parent, String name) {
		File file = new File(name);
		return file.isAbsolute() ? file : new File(parent, name);
	}

	private static int[] reservedColumns(LogicTree<?> erf, int count) {
		PointSet points = erf.getSamplingPointSet();
		Preconditions.checkState(points != null, "Source logic_tree.json has no stored point set");
		boolean[] used = new boolean[points.dimensions()];
		for (int index : erf.getSamplingPointSetDimensionIndexes())
			used[index] = true;
		int[] columns = new int[count];
		int found = 0;
		for (int d = 0; d < used.length && found < count; d++)
			if (!used[d])
				columns[found++] = d;
		Preconditions.checkState(found == count, "GMC requires %s reserved dimensions but the ERF has %s", count, found);
		return columns;
	}

	private static void copySamplingParameters(LogicTree<?> source, LogicTree<?> target) {
		SamplingMethod method = source.getSamplingMethod();
		Long seed = method != null && method.usesRandomSeed() ? source.getSamplingRandomSeed() : null;
		target.setSamplingParameters(seed, 0, method);
	}

	private static LogicTree<LogicTreeNode> combine(LogicTree<?> erf, LogicTree<LogicTreeNode> gmc, int[] columns) {
		Preconditions.checkArgument(erf.size() == gmc.size(), "ERF and GMC sample counts differ");
		List<LogicTreeLevel<? extends LogicTreeNode>> levels = new ArrayList<>(erf.getLevels());
		for (LogicTreeLevel<?> level : gmc.getLevels()) {
			Preconditions.checkState(!levels.contains(level), "Duplicate GMC level %s", level.getName());
			levels.add(level);
		}
		List<LogicTreeBranch<LogicTreeNode>> branches = new ArrayList<>(erf.size());
		for (int i = 0; i < erf.size(); i++) {
			List<LogicTreeNode> values = new ArrayList<>(levels.size());
			for (LogicTreeNode node : erf.getBranch(i))
				values.add(node);
			for (LogicTreeNode node : gmc.getBranch(i))
				values.add(node);
			LogicTreeBranch<LogicTreeNode> branch = new LogicTreeBranch<>(levels, values);
			branch.setOrigBranchWeight(erf.getBranchWeight(i));
			branch.setCustomFileName("erf_" + gmc.getBranch(i).buildFileName());
			branches.add(branch);
		}
		LogicTree<LogicTreeNode> full = LogicTree.fromExisting(levels, branches);
		copySamplingParameters(erf, full);

		PointSet stored = erf.getSamplingPointSet();
		PointSet gmcPoints = gmc.getSamplingPointSet();
		List<SamplingDimension> dimensions = new ArrayList<>(stored.dimensions());
		for (int d = 0; d < stored.dimensions(); d++)
			dimensions.add(stored.getDimension(d));
		int[] erfColumns = erf.getSamplingPointSetDimensionIndexes();
		int[] mapping = Arrays.copyOf(erfColumns, erfColumns.length + columns.length);
		for (int d = 0; d < columns.length; d++) {
			mapping[erfColumns.length + d] = columns[d];
			dimensions.set(columns[d], gmcPoints.getDimension(d));
		}
		full.setSamplingPointSet(new DimensionedPointSet(stored, dimensions), erf.getSamplingPointSetLayout(), mapping);
		return full;
	}

	private static void writeAveragedInput(File source, File output, LogicTree<LogicTreeNode> gmc,
			IncludeBackgroundOption background) throws IOException {
		Preconditions.checkState(source.isFile(), "Missing branch-averaged ERF: %s", source);
		Files.createDirectories(output.getParentFile().toPath());
		try (ZipFile zip = new ZipFile(source)) {
			FaultSystemSolution solution = FaultSystemSolution.load(zip);
			if (background != IncludeBackgroundOption.EXCLUDE)
				Preconditions.checkState(solution.getGridSourceProvider() != null,
						"Branch-averaged solution lacks gridded sources: %s", source);
			// GMC levels affect no solution files, so one stored solution serves all GMC branches.
			SolutionLogicTree.FileBuilder builder = new SolutionLogicTree.FileBuilder(output);
			builder.setSerializeGridded(background != IncludeBackgroundOption.EXCLUDE);
			builder.solution(solution, gmc.getBranch(0));
			builder.close();
		}
	}

	private static List<LogicTreeLevel<? extends LogicTreeNode>> buildGMCLevels() {
		// TODO Replace with the NSHM27 GMC levels. Each crustal GMM choice should supply both TRT entries.
		return List.of(LogicTreeLevel.forEnum(PlaceholderGMC.class, "Temporary NSHM27 GMC", "TempGMC"));
	}

	@AffectsNone
	public enum PlaceholderGMC implements ScalarIMRsLogicTreeNode {
		TEMPORARY;

		@Override
		public Map<TectonicRegionType, AttenRelSupplier> getSuppliers() {
			AttenRelRef crustal = AttenRelRef.USGS_NSHM27_TEMP_ACTIVE;
			return Map.of(TectonicRegionType.ACTIVE_SHALLOW, crustal,
					TectonicRegionType.VOLCANIC, crustal,
					TectonicRegionType.SUBDUCTION_INTERFACE, AttenRelRef.USGS_NSHM27_TEMP_INTERFACE,
					TectonicRegionType.SUBDUCTION_SLAB, AttenRelRef.USGS_NSHM27_TEMP_SLAB);
		}

		@Override
		public AttenRelSupplier getSupplier(TectonicRegionType trt) {
			return getSuppliers().get(trt);
		}

		@Override
		public String getName() {
			return "Temporary NSHM27 GMMs";
		}

		@Override
		public String getShortName() {
			return "TempGMC";
		}

		@Override
		public String getFilePrefix() {
			return "TempGMC";
		}

		@Override
		public double getNodeWeight(LogicTreeBranch<?> fullBranch) {
			return 1d;
		}
	}
}
