package org.opensha.sha.earthquake.rupForecastImpl.prvi25.logicTree;

import org.opensha.commons.logicTree.AffectsNone;
import org.opensha.commons.logicTree.LogicTreeBranch;
import org.opensha.sha.imr.ScalarIMR;
import org.opensha.sha.imr.logicTree.ScalarIMR_ParamsLogicTreeNode.SingleTRT;
import org.opensha.sha.util.TectonicRegionType;

import org.opensha.nshmp.shaded.gmm.NshmpUsgsPrviBackbone2025;

@AffectsNone
public enum PRVI25_GMM_SlabSigmaModel implements SingleTRT {
	SIGMA_NGA(PRVI25_GMM_GenericSigmaModel.SIGMA_NGA),
	SIGMA_PRVI(PRVI25_GMM_GenericSigmaModel.SIGMA_PRVI);
	
	private final PRVI25_GMM_GenericSigmaModel model;

	private PRVI25_GMM_SlabSigmaModel(PRVI25_GMM_GenericSigmaModel model) {
		this.model = model;
	}

	@Override
	public double getNodeWeight(LogicTreeBranch<?> fullBranch) {
		return model.weight;
	}

	@Override
	public String getFilePrefix() {
		return "SLAB_"+name();
	}

	@Override
	public String getShortName() {
		return model.shortName;
	}

	@Override
	public String getName() {
		return model.name;
	}

	@Override
	public TectonicRegionType getTectonicRegion() {
		return TectonicRegionType.SUBDUCTION_SLAB;
	}

	@Override
	public boolean isApplicableToIMR(ScalarIMR imr) {
		return model.isApplicableTo(imr);
	}

	@Override
	public void setParamsForIMR(ScalarIMR imr) {
		model.setParams(imr);
	}
	
	public PRVI25_GMM_GenericSigmaModel getModel() {
		return model;
	}

}
