package org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.gmc;

import java.util.Map;

import org.opensha.commons.logicTree.AffectsNone;
import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.nshmp.shaded.gmm.NshmpGmm;
import org.opensha.sha.imr.AttenRelRef;
import org.opensha.sha.imr.AttenRelSupplier;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_AttenRelSupplier;
import org.opensha.sha.imr.logicTree.ScalarIMRsLogicTreeNode;
import org.opensha.sha.util.TectonicRegionType;

public class NSHM27_GMMs {

	public static AttenRelRef ACTIVE_REF = AttenRelRef.USGS_NSHM27_ACTIVE;
	public static AttenRelRef INTERFACE_REF = AttenRelRef.USGS_NSHM27_INTERFACE;
	public static AttenRelRef SLAB_REF = AttenRelRef.USGS_NSHM27_SLAB;
	public static AttenRelRef VOLCANIC_REF = ACTIVE_REF;

	// TODO: update to the actual GMMs
	public static NshmpGmm ACTIVE_GMM = NshmpGmm.PRVI_2025_ACTIVE_CRUST_SIGMA_NGA;
	public static NshmpGmm INTERFACE_GMM = NshmpGmm.PRVI_2025_INTERFACE_SIGMA_NGA;
	public static NshmpGmm SLAB_GMM = NshmpGmm.PRVI_2025_INTRASLAB_SIGMA_NGA;
	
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
			return TectonicRegionType.SUBDUCTION_INTERFACE;
		}

	}

}
