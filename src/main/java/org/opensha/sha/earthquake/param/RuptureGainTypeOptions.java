package org.opensha.sha.earthquake.param;

public enum RuptureGainTypeOptions {
	
	U3("UCERF3 Gain","U3 Gain"),
	PROB("Probability Gain", "Prob Gain"),
	RATE("Rate Gain", "Rate Gain");
	
	private String name;
	private String shortName;
	
	private RuptureGainTypeOptions(String name, String shortName) {
		this.name = name;
		this.shortName = shortName;
	}
	
	@Override
	public String toString() {
		return name;
	}
	
	public String getCompactLabel() {
		return shortName;
	}
	
	public String getFileSafeLabel() {
		return getCompactLabel().replaceAll(" ", "_");
	}

}
