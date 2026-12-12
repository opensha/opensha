package org.opensha.sha.earthquake.faultSysSolution.mpj;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;

import org.opensha.commons.hpc.JavaShellScriptWriter;
import org.opensha.commons.hpc.pbs.BatchScriptWriter;
import org.opensha.commons.logicTree.LogicTree;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.sha.earthquake.faultSysSolution.hazard.mpj.MPJ_LogicTreeHazardCalc;
import org.opensha.sha.earthquake.faultSysSolution.hazard.mpj.MPJ_SiteLogicTreeHazardCurveCalc;

import com.google.common.base.Preconditions;

import edu.usc.kmilner.mpj.taskDispatch.MPJTaskCalculator;

/** Writes hazard jobs for existing solutions and a supplied calculation tree. */
public class MPJ_LogicTreeHazardScriptWriter {

	/**
	 * @param inputPath solution logic-tree archive path on the cluster; may use the script's directory variables
	 * @param sitesFile optional local input sites CSV to stage with the site hazard script
	 */
	public File writeScripts(RunConfig run, HPCConfig hpc, HazardConfig hazard, String inputPath,
			LogicTree<LogicTreeNode> tree, LogicTree<LogicTreeNode> analysisTree, File sitesFile) throws IOException {
		Preconditions.checkArgument(tree.size() > 0, "No logic tree branches");
		if (analysisTree != null) {
			Preconditions.checkArgument(tree.size() == analysisTree.size(), "Analysis tree size differs");
			for (int i = 0; i < tree.size(); i++)
				Preconditions.checkArgument(tree.getBranch(i).buildFileName()
						.equals(analysisTree.getBranch(i).buildFileName()), "Analysis tree differs at branch %s", i);
		}
		String dirName = run.buildDirectoryName();
		File localDir = new File(hpc.localMainDir(), dirName);
		Files.createDirectories(localDir.toPath());
		tree.write(new File(localDir, "logic_tree.json"));
		String treePath = "$DIR/logic_tree.json";
		String analysisPath = null;
		if (analysisTree != null) {
			analysisTree.write(new File(localDir, "logic_tree_analysis.json"));
			analysisPath = "$DIR/logic_tree_analysis.json";
		}

		JavaShellScriptWriter mpj = hpc.buildMPJWriter(List.of(new File("$DIR/" + hpc.jarFileName())));
		mpj.setEnvVar("MAIN_DIR", hpc.remoteMainDir().getAbsolutePath());
		mpj.setEnvVar("DIR", "$MAIN_DIR/" + dirName);
		BatchScriptWriter batch = hpc.buildBatchWriter();
		int nodes = Math.min(40, hpc.nodes());
		int minutes = hpc.jobTimeMinutes() == null ? 600 : hpc.jobTimeMinutes();
		if (hazard.minutesPerBranch() != null)
			minutes = (int)Math.ceil(Math.ceil((double)tree.size() / nodes) * hazard.minutesPerBranch());
		minutes = HazardScriptUtil.capWeek(minutes);
		String dispatch = " " + MPJTaskCalculator.argumentBuilder().exactDispatch(1)
				.threads(hpc.threadsPerNode()).build();
		String args = HazardScriptUtil.buildLogicTreeHazardArgs(localDir, hazard, tree, inputPath, treePath,
				analysisPath, "$DIR/results").baseArgs();
		writeJob(localDir, hpc, batch, mpj, "batch_hazard.slurm",
				MPJ_LogicTreeHazardCalc.class, args + dispatch, nodes, minutes);

		if (sitesFile != null) {
			Files.copy(sitesFile.toPath(), new File(localDir, "hazard_sites.csv").toPath(),
					StandardCopyOption.REPLACE_EXISTING);
			StringBuilder siteArgs = new StringBuilder();
			HazardScriptUtil.appendArg(siteArgs, "--input-file", inputPath);
			HazardScriptUtil.appendArg(siteArgs, "--logic-tree", treePath);
			if (analysisPath != null)
				HazardScriptUtil.appendArg(siteArgs, "--analysis-logic-tree", analysisPath);
			HazardScriptUtil.appendArg(siteArgs, "--sites-file", "$DIR/hazard_sites.csv");
			HazardScriptUtil.appendArg(siteArgs, "--output-dir", "$DIR/results_hazard_sites");
			HazardScriptUtil.appendArg(siteArgs, "--gridded-seis", hazard.backgroundOption().name());
			HazardScriptUtil.appendSharedArgs(siteArgs, hazard);
			writeJob(localDir, hpc, batch, mpj, "batch_hazard_sites.slurm",
					MPJ_SiteLogicTreeHazardCurveCalc.class, siteArgs + dispatch, nodes, minutes);
		}
		return localDir;
	}

	private static void writeJob(File dir, HPCConfig hpc, BatchScriptWriter batch, JavaShellScriptWriter mpj,
			String filename, Class<?> calculator, String args, int nodes, int minutes) throws IOException {
		batch.writeScript(new File(dir, filename), mpj.buildScript(calculator.getName(), args),
				minutes, nodes, hpc.threadsPerNode(), hpc.memGBPerNode(), hpc.followUpQueue());
	}
}
