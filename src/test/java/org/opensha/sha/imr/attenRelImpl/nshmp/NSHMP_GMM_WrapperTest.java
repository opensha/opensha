package org.opensha.sha.imr.attenRelImpl.nshmp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.Test;
import org.opensha.commons.data.WeightedList;
import org.opensha.commons.exceptions.WarningException;
import org.opensha.commons.param.event.ParameterChangeWarningEvent;
import org.opensha.nshmp.shaded.gmm.NshmpGmm;
import org.opensha.sha.imr.AttenRelRef;
import org.opensha.sha.imr.ScalarIMR;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper.Options;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper.RegionalCombination;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper.Single;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper.WeightedCombination;
import org.opensha.sha.imr.param.IntensityMeasureParams.PGA_Param;

public class NSHMP_GMM_WrapperTest {

	private static final NshmpGmm GMM = NshmpGmm.ASK_14_BASE;

	@Test
	public void testSingleConvenienceConstructors() {
		Single parameterized = new Single(GMM);
		assertEquals(GMM.toString(), parameterized.getName());
		assertEquals(GMM.name(), parameterized.getShortName());
		assertFalse(parameterized.getEqkRuptureParams().isEmpty());

		Single minimal = new Single(GMM, false);
		assertEquals(GMM.toString(), minimal.getName());
		assertEquals(GMM.name(), minimal.getShortName());
		assertTrue(minimal.getEqkRuptureParams().isEmpty());
	}

	@Test
	public void testWarningListenerForWrapperOptions() {
		List<ParameterChangeWarningEvent> events = new ArrayList<>();
		Options baseOptions = Options.parameterized("Test model", "Test");
		Options listeningOptions = baseOptions.withWarningListener(events::add);
		WeightedList<NshmpGmm> weights = WeightedList.evenlyWeighted(GMM);

		assertWarningDelivered(new Single(GMM, listeningOptions), events);
		assertWarningDelivered(new WeightedCombination(weights, listeningOptions), events);
		assertWarningDelivered(new RegionalCombination(weights, Map.of(), listeningOptions), events);

		triggerPgaWarning(new Single(GMM, baseOptions));
		assertEquals(3, events.size());
	}

	@Test
	public void testWarningListenerForRegistryFactories() {
		List<ParameterChangeWarningEvent> events = new ArrayList<>();
		assertWarningDelivered(AttenRelRef.WRAPPED_ASK_2014.instance(events::add), events);
		assertWarningDelivered(AttenRelRef.WRAPPED_NGAW2_NoIDR.instance(events::add), events);
		assertWarningDelivered(AttenRelRef.USGS_NSHM23_ACTIVE.instance(events::add), events);

		triggerPgaWarning(AttenRelRef.WRAPPED_ASK_2014.get());
		assertEquals(3, events.size());
	}

	private static void assertWarningDelivered(ScalarIMR imr, List<ParameterChangeWarningEvent> events) {
		int before = events.size();
		PGA_Param warnedParam = triggerPgaWarning(imr);
		assertEquals(before + 1, events.size());
		assertSame(warnedParam, events.get(before).getWarningParameter());
	}

	private static PGA_Param triggerPgaWarning(ScalarIMR imr) {
		imr.setIntensityMeasure(PGA_Param.NAME);
		PGA_Param pga = (PGA_Param) imr.getIntensityMeasure();
		double value = Math.nextUp(pga.getWarningMax());
		assertThrows(WarningException.class, () -> pga.setValue(value));
		return pga;
	}
}
