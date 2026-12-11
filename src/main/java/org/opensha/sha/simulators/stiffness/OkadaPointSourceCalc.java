/*
 * BSD 3-Clause License
 *
 * Copyright (c) 2017, Southern California Earthquake Center
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * * Redistributions of source code must retain the above copyright notice, this
 *   list of conditions and the following disclaimer.
 *
 * * Redistributions in binary form must reproduce the above copyright notice,
 *   this list of conditions and the following disclaimer in the documentation
 *   and/or other materials provided with the distribution.
 *
 * * Neither the name of the copyright holder nor the names of its
 *   contributors may be used to endorse or promote products derived from
 *   this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
 * FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */

package org.opensha.sha.simulators.stiffness;

import java.util.Arrays;

/**
 * Displacement gradients for Okada (1992) shear point sources in an elastic half-space.
 * Translated from Keith Richards-Dinger's RSQSim dc3d0.c and its station geometry in dc3d.c.
 * Each instance is a workspace for one thread. Coordinates are in meters with Z positive up.
 */
final class OkadaPointSourceCalc {
	private static final double TWO_PI = 2d * Math.PI;
	private static final double GEOMETRY_EPS = 1e-6;

	private final double alp1, alp2, alp3, alp4, alp5;
	private double sd, cd, sdcd, s2d, c2d;
	private double p, q, s, t, xy, x2, y2, d2, r, r2, r3, r5, a3, a5, qr, qrx, uy, uz, vy, vz;

	// The original DC3D0 ordering puts displacement first, then three derivatives per spatial axis.
	private final double[] real = new double[12];
	private final double[] imageA = new double[12];
	private final double[] imageB = new double[12];
	private final double[] imageC = new double[12];
	private final double[] terms = new double[12];

	OkadaPointSourceCalc(double alpha) {
		alp1 = (1d - alpha) / 2d;
		alp2 = alpha / 2d;
		alp3 = (1d - alpha) / alpha;
		alp4 = 1d - alpha;
		alp5 = alpha;
	}

	void setDip(double dipRadians) {
		sd = Math.sin(dipRadians);
		cd = Math.cos(dipRadians);
		// Match Okada's vertical-dip convention.
		if (Math.abs(cd) < GEOMETRY_EPS) {
			cd = 0d;
			sd = Math.copySign(1d, sd);
		}
		sdcd = sd * cd;
		s2d = 2d * sdcd;
		c2d = cd * cd - sd * sd;
	}

	/**
	 * Accumulates the weighted gradient at a target in source-strike coordinates, with horizontal
	 * offsets relative to the point source. Depth is positive down. Potencies are area times slip.
	 * Only indices 3 through 11 of the output are used. Returns false for a singular evaluation.
	 */
	boolean addGradient(double x, double y, double z, double depth, double strikePotency, double dipPotency,
			double weight, double[] gradient) {
		double strikeScale = strikePotency / TWO_PI;
		double dipScale = dipPotency / TWO_PI;
		double d = depth + z;
		if (!stationGeometry(x, y, d))
			return false;
		ua0(x, y, d, strikeScale, dipScale, real);

		d = depth - z;
		if (!stationGeometry(x, y, d))
			return false;
		ua0(x, y, d, strikeScale, dipScale, imageA);
		ub0(x, y, d, z, strikeScale, dipScale, imageB);
		uc0(x, y, d, z, strikeScale, dipScale, imageC);

		for (int i = 3; i < 12; i++) {
			double image = imageA[i] + imageB[i] + z * imageC[i];
			if (i >= 9)
				image += imageC[i - 9];
			double value = (i < 9 ? -real[i] : real[i]) + image;
			if (!Double.isFinite(value))
				return false;
			gradient[i] += weight * value;
		}
		return true;
	}

	// DCCon1 uses the zeroed coordinates for geometry constants only.
	private boolean stationGeometry(double x, double y, double d) {
		if (Math.abs(x) < GEOMETRY_EPS)
			x = 0d;
		if (Math.abs(y) < GEOMETRY_EPS)
			y = 0d;
		if (Math.abs(d) < GEOMETRY_EPS)
			d = 0d;

		p = y * cd + d * sd;
		q = y * sd - d * cd;
		s = p * sd + q * cd;
		t = p * cd - q * sd;
		xy = x * y;
		x2 = x * x;
		y2 = y * y;
		d2 = d * d;
		r2 = x2 + y2 + d2;
		r = Math.sqrt(r2);
		if (r == 0d)
			return false;

		r3 = r * r2;
		r5 = r3 * r2;
		a3 = 1d - 3d * x2 / r2;
		a5 = 1d - 5d * x2 / r2;
		qr = 3d * q / r5;
		qrx = 5d * qr * x / r2;
		uy = sd - 5d * y * q / r2;
		uz = cd + 5d * d * q / r2;
		vy = s - 5d * y * p * q / r2;
		vz = t + 5d * d * p * q / r2;
		return true;
	}

	private void ua0(double x, double y, double d, double strikeScale, double dipScale, double[] out) {
		Arrays.fill(out, 0d);
		if (strikeScale != 0d) {
			terms[3] = x * qr * (-alp1 + alp2 * (1d + a5));
			terms[4] = alp1 * a3 / r3 * sd + alp2 * y * qr * a5;
			terms[5] = -alp1 * a3 / r3 * cd + alp2 * d * qr * a5;
			terms[6] = alp1 * (sd / r3 - y * qr) + alp2 * 3d * x2 / r5 * uy;
			terms[7] = 3d * x / r5 * (-alp1 * y * sd + alp2 * (y * uy + q));
			terms[8] = 3d * x / r5 * (alp1 * y * cd + alp2 * d * uy);
			terms[9] = alp1 * (cd / r3 + d * qr) + alp2 * 3d * x2 / r5 * uz;
			terms[10] = 3d * x / r5 * (alp1 * d * sd + alp2 * y * uz);
			terms[11] = 3d * x / r5 * (-alp1 * d * cd + alp2 * (d * uz - q));
			for (int i = 3; i < 12; i++)
				out[i] = strikeScale * terms[i];
		}
		if (dipScale != 0d) {
			terms[3] = alp2 * p * qr * a5;
			terms[4] = -alp1 * 3d * x * s / r5 - alp2 * y * p * qrx;
			terms[5] = alp1 * 3d * x * t / r5 - alp2 * d * p * qrx;
			terms[6] = alp2 * 3d * x / r5 * vy;
			terms[7] = alp1 * (s2d / r3 - 3d * y * s / r5) + alp2 * (3d * y / r5 * vy + p * qr);
			terms[8] = -alp1 * (c2d / r3 - 3d * y * t / r5) + alp2 * 3d * d / r5 * vy;
			terms[9] = alp2 * 3d * x / r5 * vz;
			terms[10] = alp1 * (c2d / r3 + 3d * d * s / r5) + alp2 * 3d * y / r5 * vz;
			terms[11] = alp1 * (s2d / r3 - 3d * d * t / r5) + alp2 * (3d * d / r5 * vz - p * qr);
			for (int i = 3; i < 12; i++)
				out[i] += dipScale * terms[i];
		}
	}

	private void ub0(double x, double y, double d, double z, double strikeScale, double dipScale, double[] out) {
		double c = d + z;
		double rd = r + d;
		double d12 = 1d / (r * rd * rd);
		double d32 = d12 * (2d * r + d) / r2;
		double d33 = d12 * (3d * r + d) / (r2 * rd);
		double d53 = d12 * (8d * r2 + 9d * r * d + 3d * d2) / (r2 * r2 * rd);
		double d54 = d12 * (5d * r2 + 4d * r * d + d2) / r3 * d12;

		double fj1 = -3d * xy * (d33 - x2 * d54);
		double fj2 = 1d / r3 - 3d * d12 + 3d * x2 * y2 * d54;
		double fj3 = a3 / r3 - fj2;
		double fj4 = -3d * xy / r5 - fj1;
		double fk1 = -y * (d32 - x2 * d53);
		double fk2 = -x * (d32 - y2 * d53);
		double fk3 = -3d * x * d / r5 - fk2;

		Arrays.fill(out, 0d);
		if (strikeScale != 0d) {
			terms[3] = -x * qr * (1d + a5) - alp3 * fj1 * sd;
			terms[4] = -y * qr * a5 - alp3 * fj2 * sd;
			terms[5] = -c * qr * a5 - alp3 * fk1 * sd;
			terms[6] = -3d * x2 / r5 * uy - alp3 * fj2 * sd;
			terms[7] = -3d * xy / r5 * uy - x * qr - alp3 * fj4 * sd;
			terms[8] = -3d * c * x / r5 * uy - alp3 * fk2 * sd;
			terms[9] = -3d * x2 / r5 * uz + alp3 * fk1 * sd;
			terms[10] = -3d * xy / r5 * uz + alp3 * fk2 * sd;
			terms[11] = 3d * x / r5 * (-c * uz + alp3 * y * sd);
			for (int i = 3; i < 12; i++)
				out[i] = strikeScale * terms[i];
		}
		if (dipScale != 0d) {
			terms[3] = -p * qr * a5 + alp3 * fj3 * sdcd;
			terms[4] = y * p * qrx + alp3 * fj1 * sdcd;
			terms[5] = c * p * qrx + alp3 * fk3 * sdcd;
			terms[6] = -3d * x / r5 * vy + alp3 * fj1 * sdcd;
			terms[7] = -3d * y / r5 * vy - p * qr + alp3 * fj2 * sdcd;
			terms[8] = -3d * c / r5 * vy + alp3 * fk1 * sdcd;
			terms[9] = -3d * x / r5 * vz - alp3 * fk3 * sdcd;
			terms[10] = -3d * y / r5 * vz - alp3 * fk1 * sdcd;
			terms[11] = -3d * c / r5 * vz + alp3 * a3 / r3 * sdcd;
			for (int i = 3; i < 12; i++)
				out[i] += dipScale * terms[i];
		}
	}

	private void uc0(double x, double y, double d, double z, double strikeScale, double dipScale, double[] out) {
		double c = d + z;
		double q2 = q * q;
		double r7 = r5 * r2;
		double a7 = 1d - 7d * x2 / r2;
		double b5 = 1d - 5d * y2 / r2;
		double b7 = 1d - 7d * y2 / r2;
		double c5 = 1d - 5d * d2 / r2;
		double c7 = 1d - 7d * d2 / r2;
		double qr5 = 5d * q / r2;
		double qr7 = 7d * q / r2;
		double dr5 = 5d * d / r2;

		Arrays.fill(out, 0d);
		if (strikeScale != 0d) {
			terms[0] = -alp4 * a3 / r3 * cd + alp5 * c * qr * a5;
			terms[1] = 3d * x / r5 * (alp4 * y * cd + alp5 * c * (sd - y * qr5));
			terms[2] = 3d * x / r5 * (-alp4 * y * sd + alp5 * c * (cd + d * qr5));
			terms[3] = alp4 * 3d * x / r5 * (2d + a5) * cd - alp5 * c * qrx * (2d + a7);
			terms[4] = 3d / r5 * (alp4 * y * a5 * cd + alp5 * c * (a5 * sd - y * qr5 * a7));
			terms[5] = 3d / r5 * (-alp4 * y * a5 * sd + alp5 * c * (a5 * cd + d * qr5 * a7));
			terms[6] = terms[4];
			terms[7] = 3d * x / r5 * (alp4 * b5 * cd - alp5 * 5d * c / r2 * (2d * y * sd + q * b7));
			terms[8] = 3d * x / r5 * (-alp4 * b5 * sd + alp5 * 5d * c / r2 * (d * b7 * sd - y * c7 * cd));
			terms[9] = 3d / r5 * (-alp4 * d * a5 * cd + alp5 * c * (a5 * cd + d * qr5 * a7));
			terms[10] = 15d * x / r7 * (alp4 * y * d * cd + alp5 * c * (d * b7 * sd - y * c7 * cd));
			terms[11] = 15d * x / r7 * (-alp4 * y * d * sd + alp5 * c * (2d * d * cd - q * c7));
			for (int i = 0; i < 12; i++)
				out[i] = strikeScale * terms[i];
		}
		if (dipScale != 0d) {
			terms[0] = alp4 * 3d * x * t / r5 - alp5 * c * p * qrx;
			terms[1] = -alp4 / r3 * (c2d - 3d * y * t / r2) + alp5 * 3d * c / r5 * (s - y * p * qr5);
			terms[2] = -alp4 * a3 / r3 * sdcd + alp5 * 3d * c / r5 * (t + d * p * qr5);
			terms[3] = alp4 * 3d * t / r5 * a5 - alp5 * 5d * c * p * qr / r2 * a7;
			terms[4] = 3d * x / r5 * (alp4 * (c2d - 5d * y * t / r2) - alp5 * 5d * c / r2 * (s - y * p * qr7));
			terms[5] = 3d * x / r5 * (alp4 * (2d + a5) * sdcd - alp5 * 5d * c / r2 * (t + d * p * qr7));
			terms[6] = terms[4];
			terms[7] = 3d / r5 * (alp4 * (2d * y * c2d + t * b5)
					+ alp5 * c * (s2d - 10d * y * s / r2 - p * qr5 * b7));
			terms[8] = 3d / r5 * (alp4 * y * a5 * sdcd - alp5 * c * ((3d + a5) * c2d + y * p * dr5 * qr7));
			terms[9] = 3d * x / r5 * (-alp4 * (s2d - t * dr5) - alp5 * 5d * c / r2 * (t + d * p * qr7));
			terms[10] = 3d / r5 * (-alp4 * (d * b5 * c2d + y * c5 * s2d) - alp5 * c * ((3d + a5) * c2d
					+ y * p * dr5 * qr7));
			terms[11] = 3d / r5 * (-alp4 * d * a5 * sdcd - alp5 * c * (s2d - 10d * d * t / r2 + p * qr5 * c7));
			for (int i = 0; i < 12; i++)
				out[i] += dipScale * terms[i];
		}
	}
}
