package org.opensha.sha.simulators.stiffness;

import java.util.Arrays;

import org.opensha.sha.simulators.stiffness.patches.StiffnessPatch;
import org.opensha.sha.simulators.stiffness.patches.TriangularPatch;

/** Triangle stiffness using the analytical solution nearby and RSQSim point-source quadrature farther away. */
final class NearFarTriangularStiffness {
	private static final double FULL_DISTANCE = 20d;
	private static final double FULL_DISTANCE_SQ = FULL_DISTANCE * FULL_DISTANCE;
	private static final double SIX_POINT_DISTANCE = 100d;
	private static final double SIX_POINT_DISTANCE_SQ = SIX_POINT_DISTANCE * SIX_POINT_DISTANCE;

	// Dunavant quadrature from RSQSim getDunavantPtsWeights.c. Each row gives the
	// three barycentric coordinates followed by the fraction of the source area.
	private static final double[][] SIX_POINT_RULE = {
			{ 0.108103018168070, 0.445948490915965, 0.445948490915965, 0.223381589678011 },
			{ 0.445948490915965, 0.108103018168070, 0.445948490915965, 0.223381589678011 },
			{ 0.445948490915965, 0.445948490915965, 0.108103018168070, 0.223381589678011 },
			{ 0.816847572980459, 0.091576213509771, 0.091576213509771, 0.109951743655322 },
			{ 0.091576213509771, 0.816847572980459, 0.091576213509771, 0.109951743655322 },
			{ 0.091576213509771, 0.091576213509771, 0.816847572980459, 0.109951743655322 }
	};
	private static final double[][] TWELVE_POINT_RULE = {
			{ 0.501426509658179, 0.249286745170910, 0.249286745170910, 0.116786275726379 },
			{ 0.249286745170910, 0.501426509658179, 0.249286745170910, 0.116786275726379 },
			{ 0.249286745170910, 0.249286745170910, 0.501426509658179, 0.116786275726379 },
			{ 0.873821971016996, 0.063089014491502, 0.063089014491502, 0.050844906370207 },
			{ 0.063089014491502, 0.873821971016996, 0.063089014491502, 0.050844906370207 },
			{ 0.063089014491502, 0.063089014491502, 0.873821971016996, 0.050844906370207 },
			{ 0.053145049844817, 0.310352451033784, 0.636502499121399, 0.082851075618374 },
			{ 0.053145049844817, 0.636502499121399, 0.310352451033784, 0.082851075618374 },
			{ 0.310352451033784, 0.053145049844817, 0.636502499121399, 0.082851075618374 },
			{ 0.310352451033784, 0.636502499121399, 0.053145049844817, 0.082851075618374 },
			{ 0.636502499121399, 0.053145049844817, 0.310352451033784, 0.082851075618374 },
			{ 0.636502499121399, 0.310352451033784, 0.053145049844817, 0.082851075618374 }
	};

	private final double lambda;
	private final double mu;
	private final OkadaPointSourceCalc pointSource;
	private final double[] gradient = new double[12];
	private final double[] stress = new double[6];
	private final double[] receiverNormal = new double[3];
	private final double[] receiverSlip = new double[3];

	// A workspace belongs to one patch-pair distribution, which is evaluated on one thread.
	NearFarTriangularStiffness(double lambda, double mu) {
		this.lambda = lambda;
		this.mu = mu;
		pointSource = new OkadaPointSourceCalc((lambda + mu) / (lambda + 2d * mu));
	}

	double[] calcStiffness(TriangularPatch source, StiffnessPatch receiver) {
		double x = receiver.center[0] - source.center[0];
		double y = receiver.center[1] - source.center[1];
		double z = receiver.center[2] - source.center[2];
		double distanceSquared = x * x + y * y + z * z;
		if (distanceSquared > FULL_DISTANCE_SQ * source.area) {
			double[][] rule = distanceSquared > SIX_POINT_DISTANCE_SQ * source.area
					? SIX_POINT_RULE : TWELVE_POINT_RULE;
			double[] stiffness = quadrature(source, receiver, rule);
			if (stiffness != null)
				return stiffness;
		}
		return StiffnessCalc.calcStiffness(lambda, mu, source, receiver);
	}

	private double[] quadrature(StiffnessPatch source, StiffnessPatch receiver, double[][] rule) {
		// Rotate offsets into Okada's strike-aligned frame before evaluating the point sources.
		double theta = 0.5 * Math.PI - source.strike;
		double cos = Math.cos(theta);
		double sin = Math.sin(theta);
		double strikePotency = source.area * Math.cos(source.rake);
		double dipPotency = source.area * Math.sin(source.rake);
		pointSource.setDip(source.dip);
		Arrays.fill(gradient, 0d);

		double[] a = source.corner[0];
		double[] b = source.corner[1];
		double[] c = source.corner[2];
		double relativeX = receiver.center[0] - a[0];
		double relativeY = receiver.center[1] - a[1];
		double edgeBX = b[0] - a[0];
		double edgeBY = b[1] - a[1];
		double edgeCX = c[0] - a[0];
		double edgeCY = c[1] - a[1];
		for (double[] node : rule) {
			double x = relativeX - node[1] * edgeBX - node[2] * edgeCX;
			double y = relativeY - node[1] * edgeBY - node[2] * edgeCY;
			double depth = -(node[0] * a[2] + node[1] * b[2] + node[2] * c[2]);
			if (!pointSource.addGradient(x * cos + y * sin, -x * sin + y * cos, receiver.center[2], depth,
					strikePotency, dipPotency, node[3], gradient))
				return null;
		}

		// Stress and receiver vectors stay in the same local frame for projection.
		double trace = lambda * (gradient[3] + gradient[7] + gradient[11]);
		stress[0] = trace + 2d * mu * gradient[3];
		stress[1] = mu * (gradient[4] + gradient[6]);
		stress[2] = mu * (gradient[5] + gradient[9]);
		stress[3] = trace + 2d * mu * gradient[7];
		stress[4] = mu * (gradient[8] + gradient[10]);
		stress[5] = trace + 2d * mu * gradient[11];
		rotate(receiver.nu, receiverNormal, cos, sin);
		rotate(receiver.u, receiverSlip, cos, sin);
		double[] stiffness = StiffnessCalc.projectStress(stress, receiverNormal, receiverSlip);
		stiffness[0] = -stiffness[0];
		return Double.isFinite(stiffness[0]) && Double.isFinite(stiffness[1]) ? stiffness : null;
	}

	private static void rotate(double[] vector, double[] rotated, double cos, double sin) {
		rotated[0] = vector[0] * cos + vector[1] * sin;
		rotated[1] = -vector[0] * sin + vector[1] * cos;
		rotated[2] = vector[2];
	}
}
