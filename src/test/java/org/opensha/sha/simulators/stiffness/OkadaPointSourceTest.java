package org.opensha.sha.simulators.stiffness;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;
import org.opensha.commons.geo.Location;
import org.opensha.sha.earthquake.FocalMechanism;
import org.opensha.sha.simulators.stiffness.SubSectStiffnessCalculator.PatchGenerationStrategy;
import org.opensha.sha.simulators.stiffness.SubSectStiffnessCalculator.StiffnessType;
import org.opensha.sha.simulators.stiffness.patches.PatchLocation;
import org.opensha.sha.simulators.stiffness.patches.RectangularPatch;
import org.opensha.sha.simulators.stiffness.patches.StiffnessPatch;
import org.opensha.sha.simulators.stiffness.patches.TriangularPatch;

public class OkadaPointSourceTest {
	private static final double LAMBDA = 30000d;
	private static final double MU = 31000d;
	private static final double FRICTION = 0.5;

	@Test
	public void gradientsMatchReferenceDC3D0() {
		// Reference values from RSQSim bf9bf4e dc3d0.
		checkGradient(2d / 3d, 2345, -7543, -1700, 6200, 50, 731000, 0,
				6.057474428886645e-8, -1.468230050704098e-7, 1.191508653707126e-7,
				1.030514247625660e-7, -8.691460751199375e-8, 1.395985143311430e-7,
				-7.460668898427459e-8, -1.208398284433740e-8, 1.646422501569148e-8);
		checkGradient(0.7, -9800, 1200, -3350, 4300, 0, 0, 1163000,
				-9.094629895148590e-9, 5.158558472430991e-8, 2.790796036557996e-8,
				-4.381661016997406e-8, 4.854213912494448e-9, 5.141778244440398e-8,
				-4.066016778715701e-8, -9.527044612987074e-9, 2.183998724525863e-9);
		checkGradient(0.6, 900, 5600, -2300, 4500, 90, -1234000, 542000,
				-4.218025006637975e-9, 9.752958859566005e-7, 4.831978250022434e-7,
				-3.153493695854835e-7, 2.017460307197443e-8, 2.737983186030384e-7,
				-2.195656070032960e-7, -4.257823803464782e-7, -8.554997816776400e-8);
		checkGradient(0.8, 0, -4000, 0, 6400, 89.999999, 580000, -219000,
				-1.093202245133110e-7, -1.874774244730588e-7, 2.657967771903175e-7,
				-6.524998052623995e-9, -6.510080785624137e-8, -7.075106665131140e-8,
				-2.657967771903175e-7, 7.075106665131136e-8, 1.046526194217315e-7);
	}

	private static void checkGradient(double alpha, double x, double y, double z, double depth, double dip,
			double strikePotency, double dipPotency, double... expected) {
		var point = new OkadaPointSourceCalc(alpha);
		point.setDip(Math.toRadians(dip));
		double[] gradient = new double[12];
		assertFalse(point.addGradient(0, 0, -depth, depth, strikePotency, dipPotency, 1, gradient));
		assertTrue(point.addGradient(x, y, z, depth, strikePotency, dipPotency, 0.25, gradient));
		assertTrue(point.addGradient(x, y, z, depth, strikePotency, dipPotency, 0.75, gradient));
		assertArrayEquals(expected, Arrays.copyOfRange(gradient, 3, 12), 2e-19);
	}

	@Test
	public void nearFarDistributionMatchesRSQSimQuadratureAndExactNearField() {
		StiffnessPatch source = new TriangularPatch(new double[][] {
				{ 0, 0, -5000 }, { 1120, -840, -6400 }, { 1200, 1600, -5000 }
		}, 39);
		StiffnessPatch near = receiver(5300, -2800, -4500);
		StiffnessPatch middle = receiver(18000, -25000, -7300);
		StiffnessPatch far = receiver(149000, 8000, -6900);
		var calc = new SubSectStiffnessCalculator(List.of(), 2, LAMBDA, MU, FRICTION,
				PatchGenerationStrategy.TRIANGULAR_NEAR_FAR, 1d);
		var sources = List.of(location(source));
		var receivers = List.of(location(near), location(middle), location(far));
		var distribution = calc.calcStiffnessDistribution(sources, receivers, null);

		double[] exactNear = StiffnessCalc.calcStiffness(LAMBDA, MU, source, near);
		assertStress(exactNear[0], exactNear[1], distribution, 0, 0d);
		// Reference values from RSQSim approxTgf, including its rotations and stress projection.
		assertStress(-0.0012231721798091381, 0.00015650379008535229, distribution, 1, 2e-16);
		assertStress(5.0090946367026812e-6, 2.0749760950235732e-6, distribution, 2, 5e-18);

		var auto = new SubSectStiffnessCalculator(List.of(), 2, LAMBDA, MU, FRICTION,
				PatchGenerationStrategy.AUTO, 1d);
		StiffnessPatch rectangle = receiver(0, 0, -5000);
		var mixed = auto.calcStiffnessDistribution(List.of(location(source), location(rectangle)), receivers, null);
		for (int r = 0; r < receivers.size(); r++) {
			assertEquals(distribution.get(StiffnessType.SIGMA)[r][0], mixed.get(StiffnessType.SIGMA)[r][0], 0d);
			assertEquals(distribution.get(StiffnessType.TAU)[r][0], mixed.get(StiffnessType.TAU)[r][0], 0d);
			double[] exactRectangle = StiffnessCalc.calcStiffness(LAMBDA, MU, rectangle, receivers.get(r).patch);
			assertEquals(exactRectangle[0], mixed.get(StiffnessType.SIGMA)[r][1], 0d);
			assertEquals(exactRectangle[1], mixed.get(StiffnessType.TAU)[r][1], 0d);
		}

		var exact = new SubSectStiffnessCalculator(List.of(), 2, LAMBDA, MU, FRICTION,
				PatchGenerationStrategy.TRIANGULAR, 1d);
		assertArrayEquals(exact.calcSelfStiffness(sources), calc.calcSelfStiffness(sources), 0d);
		double limit = 1e-7;
		var capped = calc.calcStiffnessDistribution(sources, receivers, new double[] { limit, limit, limit });
		for (int r = 0; r < receivers.size(); r++)
			assertEquals(Math.copySign(limit * (source.area / receivers.get(r).patch.area),
					distribution.get(StiffnessType.CFF)[r][0]), capped.get(StiffnessType.CFF)[r][0], 0d);
	}

	private static RectangularPatch receiver(double x, double y, double z) {
		return new RectangularPatch(new double[] { x, y, z }, 1800, 2500, new FocalMechanism(212, 61, 138));
	}

	private static PatchLocation location(StiffnessPatch patch) {
		return new PatchLocation(patch, new Location(34, -118, -patch.center[2] / 1000d),
				new Location[patch.corner.length]);
	}

	private static void assertStress(double sigma, double tau,
			SubSectStiffnessCalculator.StiffnessDistribution distribution, int receiver, double tolerance) {
		assertEquals(sigma, distribution.get(StiffnessType.SIGMA)[receiver][0], tolerance);
		assertEquals(tau, distribution.get(StiffnessType.TAU)[receiver][0], tolerance);
	}
}
