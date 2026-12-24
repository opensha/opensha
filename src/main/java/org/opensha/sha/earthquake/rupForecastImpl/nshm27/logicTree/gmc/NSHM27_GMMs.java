package org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.gmc;

import java.util.List;
import java.util.Map;

import org.opensha.commons.logicTree.AffectsNone;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.nshmp.shaded.gmm.NshmpGmm;
import org.opensha.nshmp.shaded.gmm.NshmpGmmInput;
import org.opensha.nshmp.shaded.gmm.NshmpImt;
import org.opensha.sha.imr.AttenRelRef;
import org.opensha.sha.imr.AttenRelSupplier;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_AttenRelSupplier;
import org.opensha.sha.imr.logicTree.ScalarIMRsLogicTreeNode;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Preconditions;

public class NSHM27_GMMs {

	public static AttenRelRef ACTIVE_REF = AttenRelRef.USGS_NSHM27_ACTIVE;
	public static AttenRelRef INTERFACE_REF = AttenRelRef.USGS_NSHM27_INTERFACE;
	public static AttenRelRef SLAB_REF = AttenRelRef.USGS_NSHM27_SLAB;
	public static AttenRelRef VOLCANIC_REF = ACTIVE_REF;

	// TODO: enable strict mode when replacing the temporary GMMs. The temporary slab model splits each
	// epistemic choice into two sigma leaves.
	private static final boolean STRICT_EPISTEMIC_TREE = false;

	public static NshmpGmm ACTIVE_GMM = NshmpGmm.PRVI_2025_ACTIVE_CRUST_SIGMA_NGA;
	public static NshmpGmm INTERFACE_GMM = NshmpGmm.PRVI_2025_INTERFACE_SIGMA_NGA;
	public static NshmpGmm SLAB_GMM = NshmpGmm.PRVI_2025_INTRASLAB_SIGMA_NGA;

	/**
	 * Checks the configured GMMs at a reference input for each hazard period. The sampled epistemic level assumes
	 * that the corresponding weights and labels apply throughout the model's input domain.
	 */
	public static void validateEpistemicTrees(double[] periods) {
		NshmpGmmInput input = NshmpGmmInput.builder().withDefaults().build();
		List<NshmpGmm> gmms = List.of(Crustal.CRUSTAL.gmm, Interface.INTERFACE.gmm, Intraslab.INTRASLAB.gmm);
		for (double period : periods) {
			Preconditions.checkArgument(Double.isFinite(period) && (period >= 0d || period == -1d),
					"Invalid GMC hazard period: %s", period);
			NshmpImt imt = period == 0d ? NshmpImt.PGA : period == -1d ? NshmpImt.PGV : NshmpImt.fromPeriod(period);
			for (NshmpGmm gmm : gmms) {
				String context = gmm.name() + " (" + imt + ")";
				Preconditions.checkState(gmm.supportedImts().contains(imt), "%s does not support %s", gmm.name(), imt);
				NSHM27_GMM_EpistemicModels.validateTree(gmm.instance(imt).calc(input), context, STRICT_EPISTEMIC_TREE);
			}
		}
	}
	
	@AffectsNone
	public enum Crustal implements ScalarIMRsLogicTreeNode, LogicTreeNode.FixedWeightNode {
		CRUSTAL(ACTIVE_GMM, "NSHM27-Crustal", 1d); 
		
		private NshmpGmm gmm;
		private String shortName;
		private double weight;

		private Crustal(NshmpGmm gmm, String shortName, double weight) {
			this.gmm = gmm;
			this.shortName = shortName;
			this.weight = weight;
			
		}

		@Override public String getFilePrefix() { return name(); }
		@Override public String getShortName() { return shortName; }
		@Override public String getName() { return shortName; }
		@Override public double getNodeWeight() { return weight; }

		@Override
		public Map<TectonicRegionType, AttenRelSupplier> getSuppliers() {
			NSHMP_AttenRelSupplier supplier = new NSHMP_AttenRelSupplier(gmm, shortName, false);
			return Map.of(TectonicRegionType.ACTIVE_SHALLOW, supplier,
					TectonicRegionType.VOLCANIC, supplier);
		}

		@Override
		public AttenRelSupplier getSupplier(TectonicRegionType trt) {
			return getSuppliers().get(trt);
		}

	}
	
	@AffectsNone
	public enum Interface implements ScalarIMRsLogicTreeNode.SingleTRT, LogicTreeNode.FixedWeightNode {
		INTERFACE(INTERFACE_GMM, "NSHM27-Interface", 1d);
		
		private NshmpGmm gmm;
		private String shortName;
		private double weight;

		private Interface(NshmpGmm gmm, String shortName, double weight) {
			this.gmm = gmm;
			this.shortName = shortName;
			this.weight = weight;
			
		}

		@Override public String getFilePrefix() { return name(); }
		@Override public String getShortName() { return shortName; }
		@Override public String getName() { return shortName; }
		@Override public double getNodeWeight() { return weight; }

		@Override
		public AttenRelSupplier getSupplier() {
			return new NSHMP_AttenRelSupplier(gmm, shortName, false);
		}

		@Override
		public TectonicRegionType getTectonicRegion() {
			return TectonicRegionType.SUBDUCTION_INTERFACE;
		}

	}
	
	@AffectsNone
	public enum Intraslab implements ScalarIMRsLogicTreeNode.SingleTRT, LogicTreeNode.FixedWeightNode {
		INTRASLAB(SLAB_GMM, "NSHM27-Intraslab", 1d);
		
		private NshmpGmm gmm;
		private String shortName;
		private double weight;

		private Intraslab(NshmpGmm gmm, String shortName, double weight) {
			this.gmm = gmm;
			this.shortName = shortName;
			this.weight = weight;
			
		}

		@Override public String getFilePrefix() { return name(); }
		@Override public String getShortName() { return shortName; }
		@Override public String getName() { return shortName; }
		@Override public double getNodeWeight() { return weight; }

		@Override
		public AttenRelSupplier getSupplier() {
			return new NSHMP_AttenRelSupplier(gmm, shortName, false);
		}

		@Override
		public TectonicRegionType getTectonicRegion() {
			return TectonicRegionType.SUBDUCTION_SLAB;
		}

	}

}
