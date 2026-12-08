package org.opensha.sha.earthquake.faultSysSolution.mpj;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.util.Map;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;
import org.junit.Test;
import org.opensha.sha.earthquake.faultSysSolution.util.FaultSysHazardCalcSettings;
import org.opensha.sha.imr.AttenRelRef;
import org.opensha.sha.util.TectonicRegionType;

public class HazardGMMOptionsTest {

	@Test
	public void testExplicitMappingsRoundTrip() throws ParseException {
		CommandLine cmd = writerOptions("--trt-gmpe", "ACTIVE_SHALLOW:ASK_2014",
				"--trt-gmpe", "VOLCANIC:ASK_2014");
		HazardConfig hazard = HazardConfig.builder()
				.gmpe(TectonicRegionType.SUBDUCTION_SLAB, AttenRelRef.PSBAH_2020_GLOBAL_SLAB)
				.forCMD(cmd)
				.build();
		Map<TectonicRegionType, AttenRelRef> expected = Map.of(
				TectonicRegionType.ACTIVE_SHALLOW, AttenRelRef.ASK_2014,
				TectonicRegionType.VOLCANIC, AttenRelRef.ASK_2014);
		assertEquals(expected, hazard.trtGmpes());

		String args = HazardScriptUtil.buildSharedArgs(hazard).trim();
		assertEquals(expected, FaultSysHazardCalcSettings.getGMMs(calculatorOptions(args.split(" +"))));
	}

	@Test
	public void testLegacyOptionReplacesExplicitWriterDefaults() throws ParseException {
		HazardConfig hazard = HazardConfig.builder()
				.gmpe(TectonicRegionType.VOLCANIC, AttenRelRef.ASK_2014)
				.forCMD(writerOptions("--gmpe", "ASK_2014"))
				.build();
		assertEquals("--gmpe ASK_2014", HazardScriptUtil.buildSharedArgs(hazard).trim());
		assertEquals(FaultSysHazardCalcSettings.getDefaultGMMs(),
				FaultSysHazardCalcSettings.getGMMs(calculatorOptions()));
	}

	@Test
	public void testMixedOptionsRejected() throws ParseException {
		String[] args = { "--gmpe", "ASK_2014", "--trt-gmpe", "VOLCANIC:ASK_2014" };
		CommandLine writerCmd = writerOptions(args);
		CommandLine calcCmd = calculatorOptions(args);
		assertThrows(IllegalArgumentException.class, () -> HazardConfig.builder().forCMD(writerCmd));
		assertThrows(IllegalStateException.class, () -> FaultSysHazardCalcSettings.getGMMs(calcCmd));
		assertThrows(IllegalArgumentException.class, () -> HazardConfig.builder()
				.gmpe(AttenRelRef.ASK_2014)
				.gmpe(TectonicRegionType.VOLCANIC, AttenRelRef.ASK_2014)
				.build());
	}

	private static CommandLine writerOptions(String... args) throws ParseException {
		Options options = new Options();
		HazardConfig.addOptions(options);
		return new DefaultParser().parse(options, args);
	}

	private static CommandLine calculatorOptions(String... args) throws ParseException {
		Options options = new Options();
		FaultSysHazardCalcSettings.addCommonOptions(options, false);
		return new DefaultParser().parse(options, args);
	}
}
