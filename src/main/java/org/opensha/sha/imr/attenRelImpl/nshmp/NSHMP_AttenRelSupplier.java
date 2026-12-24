package org.opensha.sha.imr.attenRelImpl.nshmp;

import org.opensha.sha.imr.AttenRelSupplier;
import org.opensha.sha.imr.ScalarIMR;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper.Options;

import org.opensha.nshmp.shaded.gmm.NshmpGmm;

public class NSHMP_AttenRelSupplier implements AttenRelSupplier {
	
	private final NshmpGmm gmm;
	private final Options options;
	private final GroundMotionLogicTreeFilter treefilter;

	public NSHMP_AttenRelSupplier(NshmpGmm gmm) {
		this(gmm, true);
	}
	
	public NSHMP_AttenRelSupplier(NshmpGmm gmm, boolean parameterize) {
		this(gmm, gmm.name(), parameterize);
	}
	
	public NSHMP_AttenRelSupplier(NshmpGmm gmm, String shortName, boolean parameterize) {
		this(gmm, shortName, parameterize, null);
	}
	
	public NSHMP_AttenRelSupplier(NshmpGmm gmm, String shortName, boolean parameterize, GroundMotionLogicTreeFilter treefilter) {
		this.gmm = gmm;
		this.options = new Options(gmm.toString(), shortName, parameterize);
		this.treefilter = treefilter;
	}

	@Override
	public ScalarIMR get() {
		NSHMP_GMM_Wrapper ret = new NSHMP_GMM_Wrapper.Single(gmm, options);
		ret.setParamDefaults();
		if (treefilter != null)
			ret.setGroundMotionTreeFilter(treefilter);
		return ret;
	}

	@Override
	public String getShortName() {
		return options.shortName();
	}

	@Override
	public String getName() {
		return options.name();
	}

}
