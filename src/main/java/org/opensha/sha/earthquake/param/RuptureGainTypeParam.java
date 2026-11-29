package org.opensha.sha.earthquake.param;

import java.util.EnumSet;

import org.opensha.commons.param.impl.EnumParameter;

public class RuptureGainTypeParam extends EnumParameter<RuptureGainTypeOptions> {
	
	private static final long serialVersionUID = 1L;
	
	// TODO remove BPT from class name and these statics
	public static final String NAME = "Rupture Gain Calc Type";
	public static final String INFO = "This is for setting the different types of rupture gain options defined in UCERF3"
			+ " probability model";

	public RuptureGainTypeParam() {
		this(RuptureGainTypeOptions.U3);
	}

	public RuptureGainTypeParam(RuptureGainTypeOptions defaultValue) {
		this(defaultValue, EnumSet.allOf(RuptureGainTypeOptions.class));
	}

	public RuptureGainTypeParam(RuptureGainTypeOptions defaultValue, EnumSet<RuptureGainTypeOptions> allowedValues) {
		super(NAME, allowedValues, defaultValue, null);
		setInfo(INFO);
	}

}
