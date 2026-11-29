package org.opensha.sha.earthquake.faultSysSolution.erf.td;

import static org.opensha.sha.earthquake.faultSysSolution.erf.td.TimeDepUtils.*;

import org.opensha.commons.data.TimeSpan.DurationUnits;

import java.io.File;
import java.io.FileWriter;
import java.util.EnumSet;
import java.util.List;

import org.opensha.commons.data.function.EvenlyDiscretizedFunc;
import org.opensha.commons.exceptions.ConstraintException;
import org.opensha.commons.param.ParameterList;
import org.opensha.commons.param.event.ParameterChangeEvent;
import org.opensha.commons.param.event.ParameterChangeListener;
import org.opensha.commons.param.impl.DoubleParameter;
import org.opensha.commons.param.impl.EnumParameter;
import org.opensha.commons.param.impl.EnumParameterizedModelarameter;
import org.opensha.sha.earthquake.calc.recurInterval.EqkProbDistCalc;
import org.opensha.sha.earthquake.faultSysSolution.FaultSystemSolution;
import org.opensha.sha.earthquake.param.BPTAveragingTypeOptions;
import org.opensha.sha.earthquake.param.BPTAveragingTypeParam;
import org.opensha.sha.earthquake.param.RuptureGainTypeOptions;
import org.opensha.sha.earthquake.param.RuptureGainTypeParam;

import com.google.common.base.Preconditions;

public class UCERF3_ProbabilityModel extends AbstractProbDistProbabilityModel implements ParameterChangeListener {
	
	private int rupGainType = 0; // default to U3 gain
	
	final static boolean extrapolateCondProbs = true;
		
	/*
	 * Parameters; currently keeping things simpler by not storing/updating primitive versions, can revisit
	 * if that becomes a bottleneck.
	 */
	private EnumParameterizedModelarameter<AperiodicityModels, AperiodicityModel> aperiodicityParam;
	private EnumParameter<RenewalModels> renewalModelParam;
	private EnumParameterizedModelarameter<HistoricalOpenIntervals, HistoricalOpenInterval> histOpenIntervalParam;
	// TODO: refactor to remove BPT from the name of this and the corresponding enum
	private BPTAveragingTypeParam averagingTypeParam;
	private RuptureGainTypeParam ruptureGainTypeParam;
	private DoubleParameter renewalModelBiasCorr;
	
	private ParameterList params;
	
	/*
	 * Input data that is fixed
	 */
	private final double[] sectAreas;
	
	/*
	 * Cached data that needs to be maintained and cleared if settings change
	 */
	private double[] cachedAveRupCondRecurIntervals;
	
	private boolean saveDebugInfo = false;
	private volatile String debugString = null;
	
	public UCERF3_ProbabilityModel(FaultSystemSolution sol,
			AperiodicityModels aperiodicityModel, RenewalModels renewalModel,
			HistoricalOpenIntervals histOpenInterval, BPTAveragingTypeOptions averagingType) {
		this(sol, sol.calcTotParticRateForAllSects(), aperiodicityModel, renewalModel, histOpenInterval, averagingType);
	}
	
	public UCERF3_ProbabilityModel(FaultSystemSolution sol, double[] longTermPartRateForSectArray,
			AperiodicityModels aperiodicityModel, RenewalModels renewalModel,
			HistoricalOpenIntervals histOpenInterval, BPTAveragingTypeOptions averagingType) {
		this(sol, longTermPartRateForSectArray,
				aperiodicityModel, EnumSet.allOf(AperiodicityModels.class),
				renewalModel, EnumSet.allOf(RenewalModels.class),
				histOpenInterval, EnumSet.allOf(HistoricalOpenIntervals.class),
				averagingType, EnumSet.allOf(BPTAveragingTypeOptions.class));
	}
	
	public UCERF3_ProbabilityModel(FaultSystemSolution sol, double[] longTermPartRateForSectArray,
			AperiodicityModels aperiodicityModel, EnumSet<AperiodicityModels> supportedAperiodicityModels,
			RenewalModels renewalModel, EnumSet<RenewalModels> supportedRenewalModels,
			HistoricalOpenIntervals histOpenInterval, EnumSet<HistoricalOpenIntervals> supportedHistOpenIntervals,
			BPTAveragingTypeOptions averagingType, EnumSet<BPTAveragingTypeOptions> supportedAveragingTypes) {
		super(sol, longTermPartRateForSectArray);
		params = new ParameterList();
		
		aperiodicityParam = AperiodicityModels.buildParameter(sol, supportedAperiodicityModels, aperiodicityModel);
		aperiodicityParam.addParameterChangeListener(this);
		if (supportedAperiodicityModels.size() > 1 || aperiodicityParam.getValue().getAdjustableParameters() != null)
			// display it if we have multiple options, or a single option with its own parameters
			params.addParameter(aperiodicityParam);
		
		renewalModelParam = RenewalModels.buildParameter(supportedRenewalModels, renewalModel);
		renewalModelParam.addParameterChangeListener(this);
		if (supportedRenewalModels.size() > 1)
			// display it if we have multiple options
			params.addParameter(renewalModelParam);
		
		histOpenIntervalParam = HistoricalOpenIntervals.buildParameter(sol, supportedHistOpenIntervals, histOpenInterval);
		histOpenIntervalParam.addParameterChangeListener(this);
		if (supportedHistOpenIntervals.size() > 1 || histOpenIntervalParam.getValue().getAdjustableParameters() != null)
			// display it if we have multiple options, or a single option with its own parameters
			params.addParameter(histOpenIntervalParam);
		
		averagingTypeParam = new BPTAveragingTypeParam(averagingType, supportedAveragingTypes);
		averagingTypeParam.addParameterChangeListener(this);
		if (averagingTypeParam.getConstraint().size() > 1)
			params.addParameter(averagingTypeParam);
		
		ruptureGainTypeParam = new RuptureGainTypeParam(); // defaults to U3
    	rupGainType = 0; // set local primitive to U3
		ruptureGainTypeParam.addParameterChangeListener(this);
		if (ruptureGainTypeParam.getConstraint().size() > 1)
			params.addParameter(ruptureGainTypeParam);
		
		renewalModelBiasCorr = new DoubleParameter("Renewal Model Bias Correction", 0.01, 100.0, Double.valueOf(1));
		renewalModelBiasCorr.setInfo("The probabiliy for each rupture is multiplied by this value to correct for any bias inferred from Monte Carlo simulations");
		renewalModelBiasCorr.setDefaultValue(1.0);
		renewalModelBiasCorr.addParameterChangeListener(this);
		params.addParameter(renewalModelBiasCorr);
		
		sectAreas = fltSysRupSet.getAreaForAllSections();
	}
	
	
	public void setBiasCorrection(double biasCorr) {
		renewalModelBiasCorr.setValue(biasCorr);
	}
	
	public double getBiasCorrection() {
		return renewalModelBiasCorr.getValue();
	}


	/**
	 * Renewal model bias correction is applied here (not in getProbabilityGain).
	 */
	@Override
	public double getProbability(int fltSysRupIndex, double ruptureRate, long forecastStartTimeMillis, double durationYears) {
		double gain = getProbabilityGain(fltSysRupIndex, forecastStartTimeMillis, durationYears);
		if(rupGainType==0) // UCERF3 gain definition
			return rateToNonPoissonProbU3(ruptureRate*gain, durationYears)/renewalModelBiasCorr.getValue();
		else if (rupGainType==1) // prob gain
			return gain*rateToPoissonProb(ruptureRate, durationYears)/renewalModelBiasCorr.getValue();
		else if (rupGainType==2) // rate gain
			return rateToPoissonProb(gain*ruptureRate, durationYears)/renewalModelBiasCorr.getValue();
		else
			throw new RuntimeException("Bad rupGainType value (mut be 1, 2, or 3); yours is "+rupGainType);
	}

	@Override
	/**
	 * Renewal model bias correction is not applied here.
	 */
	public double getProbabilityGain(int fltSysRupIndex, long presentTimeMillis,
			double durationYears) {
		
		final AperiodicityModel aperiodicityModel = aperiodicityParam.getValue();
		final double aperiodicity = aperiodicityModel.getRuptureAperiodicity(fltSysRupIndex);
		final RenewalModels renewalModel = getRenewalModelChoice();
		final EqkProbDistCalc normProbDistCalc = getNormProbDistCalc(renewalModel, aperiodicity);
		
		final BPTAveragingTypeOptions averagingType = averagingTypeParam.getValue();
		final boolean aveRecurIntervals = averagingType.isAveRI();
		final boolean aveNormTimeSinceLast = averagingType.isAveNTS();
		
		// historical open interval in years, or 0 if no historic open interval
		final double histOpenInterval = histOpenIntervalParam.getValue().getRuptureOpenInterval(fltSysRupIndex, presentTimeMillis);
		
		final List<Integer> rupSubSects = fltSysRupSet.getSectionsIndicesForRup(fltSysRupIndex);

		// get the average conditional recurrence interval
		// this gets the cached value and is updated automatically if averagingTypeParam changes
		double aveCondRecurInterval = getAveCondRecurIntervalForFltSysRups()[fltSysRupIndex];
		
		// get aveTimeSinceLastWhereKnownYears
		double aveTimeSinceLastWhereKnownYears;
		double aveNormTimeSinceLastEventWhereKnown=Double.NaN;
		
		// these were separate methods in the old implementations that set a bunch of global variables
		// simpler and safer to embed here, now combined as a single method
		double totRupArea = 0;
		double totRupAreaWithDateOfLast = 0;
		int numWithDateOfLast = 0;
		boolean allSectionsHadDateOfLast = true;
		boolean noSectionsHadDateOfLast = true;
		double tmpSumDOLE = 0d;
		for (int s : rupSubSects) {
			long dateOfLast = sectDOLE[s];
			double area = sectAreas[s];
			totRupArea += area;
			if (dateOfLast != Long.MIN_VALUE && dateOfLast <= presentTimeMillis) {
				noSectionsHadDateOfLast = false;
				if (aveNormTimeSinceLast) {
					tmpSumDOLE += area*DurationUnits.YEARS.fromMillis(presentTimeMillis-dateOfLast)*sectlongTermPartRates[s];
//// DEBUG
//if(fltSysRupIndex==482173) {
//	double MILLISEC_TO_YEARS = 1.0/(365.25*24*60*60*1000);
//	double nts = ((double)(presentTimeMillis-dateOfLast)*MILLISEC_TO_YEARS)*sectlongTermPartRates[s];
//int yrLast = (int)(((double)dateOfLast*MILLISEC_TO_YEARS))+1970;
//System.out.println("here\t"+s+"\t"+yrLast+"\t"+(float)(1.0/sectlongTermPartRates[s])+"\t"+(float)nts
//		+"\t"+(float)area+"\t"+fltSysRupSet.getFaultSectionData(s).getName());
//}			
				} else { // average time since
					tmpSumDOLE += (double)dateOfLast*area;
				}
				totRupAreaWithDateOfLast += area;
				numWithDateOfLast+=1;
			}
			else {
				allSectionsHadDateOfLast = false;
				
//// DEBUG
//if(fltSysRupIndex==482173) {
//double MILLISEC_TO_YEARS = 1.0/(365.25*24*60*60*1000);
//double nts = ((double)(presentTimeMillis-dateOfLast)*MILLISEC_TO_YEARS)*sectlongTermPartRates[s];
//int yrLast = (int)(((double)dateOfLast*MILLISEC_TO_YEARS))+1970;
//System.out.println("here\t"+s+"\t"+yrLast+"\t"+(float)(1.0/sectlongTermPartRates[s])+"\t"+(float)nts
//	+"\t"+(float)area+"\t"+fltSysRupSet.getFaultSectionData(s).getName());
//}			
				
			}
		}
		if (numWithDateOfLast > 0) {
			if (aveNormTimeSinceLast) {
				aveNormTimeSinceLastEventWhereKnown = tmpSumDOLE/totRupAreaWithDateOfLast; 
				// the following has misleading name if not all sections have DOLE and RIs differ on those sections.
				// For example, if one section w/ no DOLE has very high RI, ave time since last will be much greater
				// than it actually is where known due to higher aveCondRI.
				aveTimeSinceLastWhereKnownYears = aveNormTimeSinceLastEventWhereKnown*aveCondRecurInterval;  // this is misleading if not all sections had date of last
			} else {
				long aveDOLE = Math.round(tmpSumDOLE/totRupAreaWithDateOfLast);  // epoch millis
				aveTimeSinceLastWhereKnownYears = DurationUnits.YEARS.fromMillis(presentTimeMillis-aveDOLE);
				// fix slightly negative values
				if(aveTimeSinceLastWhereKnownYears<0 && aveTimeSinceLastWhereKnownYears>-0.001)
					aveTimeSinceLastWhereKnownYears=0;
			}
		} else {
			aveTimeSinceLastWhereKnownYears = Double.NaN;
		}
		
		Preconditions.checkState(Double.isNaN(aveTimeSinceLastWhereKnownYears)
				|| aveTimeSinceLastWhereKnownYears >= 0, "aveTimeSinceLastWhereKnownYears=%s", aveTimeSinceLastWhereKnownYears);
		
		double expNum = durationYears/aveCondRecurInterval;
		
		float fractAreaWithDateOfLast = (float)(totRupAreaWithDateOfLast/totRupArea);
		
		double probGain;
		double condProb;
		double condRecurIntWhereUnknown = Double.NaN;
		
// boolean probCase=false;			
		boolean extrapolated = false;
		if (allSectionsHadDateOfLast) {
			condProb = computeCondProbFast(normProbDistCalc, aveCondRecurInterval, aveTimeSinceLastWhereKnownYears, durationYears, aperiodicity, false);
			if(Double.isNaN(condProb) && extrapolateCondProbs) {
				condProb = computeCondProbFast(normProbDistCalc, aveCondRecurInterval, aveTimeSinceLastWhereKnownYears, durationYears, aperiodicity, true);
				extrapolated = true;
			}
			probGain = condProb/expNum;	
			Preconditions.checkState(probGain >= 0d, // || (probGain == 0d && (float)aveTimeSinceLastWhereKnownYears == 0f),
					"Bad probGain=%s where all sections have date of last.\n"
					+ "\taveCondRecurInterval=%s\taveTimeSinceLastWhereKnownYears=%s\n"
					+ "\thistOpenInterval=%s\tdurationYears=%s\texpNum=%s\n"+
					"\tcondProb=%s\taper=%s",
					probGain, aveCondRecurInterval, aveTimeSinceLastWhereKnownYears, histOpenInterval, durationYears, expNum, condProb, aperiodicity);
		} else if (noSectionsHadDateOfLast) {
			condProb = computeCondProbForUnknownDateOfLastFast(normProbDistCalc, aveCondRecurInterval, histOpenInterval, durationYears, aperiodicity);
			if(Double.isNaN(condProb) && extrapolateCondProbs) { // zero probability of making it to histOpenInterval; use histOpenInterval or last viable cond prob
				condProb = computeCondProbFast(normProbDistCalc, aveCondRecurInterval, histOpenInterval, durationYears, aperiodicity, true);
				extrapolated = true;
			}
			probGain = condProb/expNum;	

			
// FOLLOWING IS DEBUGGING OLD CODE; DELETE?
//if(condProb<0 || Double.isInfinite(condProb) || Double.isNaN(condProb)) {
//	double cdfVal = normProbDistCalc.getCDF().getInterpolatedY(histOpenInterval/aveCondRecurInterval);
//	String name = fltSysRupSet.getFaultSectionDataForRupture(fltSysRupIndex).get(0).getName();
//	System.out.println("PROBLEM: "+condProb+"\t"+aveCondRecurInterval+"\t"+histOpenInterval+"\t"+durationYears+"\t"+aperiodicity+"\t"+(float)cdfVal+"\t"+name);
//	probGain = 1;
////	double prob = normProbDistCalc.getCondProbForUnknownTimeSinceLastEvent(
////			durationYears/aveCondRecurInterval, histOpenInterval/aveCondRecurInterval);
////	System.out.println(prob+"\t"+normProbDistCalc.getCDF().size()+"\t"+normProbDistCalc.getCDF().getDelta()+"\t"+aperiodicity);
//}

			Preconditions.checkState(probGain > 0d, "Bad probGain=%s where no sections have date of last.\n"
					+ "\taveCondRecurInterval=%s\thistOpenInterval=%s\n"
					+ "\tdurationYears=%s\texpNum=%s\tcondProb=%s",
					probGain, aveCondRecurInterval, histOpenInterval, durationYears, expNum, condProb);
		} else {
			// case where some have date of last; loop over all possibilities for those that don't
			// this normalized CDF is much coarser than the CDF used in the regular calculations
			EvenlyDiscretizedFunc normCDF = getIntegrationNormCDF(renewalModel, aperiodicity);
			double sumCondProbGain=0;
			double totWeight=0;
			double areaWithOutDateOfLast = totRupArea-totRupAreaWithDateOfLast;
			
			condRecurIntWhereUnknown = computeAveCondRecurIntForFltSysRupsWhereDateLastUnknown(fltSysRupIndex, aveRecurIntervals, presentTimeMillis);
			
			if(aveNormTimeSinceLast) {
				for (int i=0;i<normCDF.size();i++) {
					double normTimeSinceWhereUnknownOption = normCDF.getX(i);
					// this is the probability of the date of last event (not considering hist open interval)
					double relProbForTimeSinceLast = 1.0-normCDF.getY(i);
					if(normTimeSinceWhereUnknownOption*condRecurIntWhereUnknown>=histOpenInterval && relProbForTimeSinceLast>1e-15) {
						double aveNormTS = (normTimeSinceWhereUnknownOption*areaWithOutDateOfLast + aveNormTimeSinceLastEventWhereKnown*totRupAreaWithDateOfLast)/totRupArea;
						double condProbTemp = computeCondProbFast(normProbDistCalc, 1.0, aveNormTS, durationYears/aveCondRecurInterval, aperiodicity, false);
						if(Double.isNaN(condProbTemp) && extrapolateCondProbs) {
							condProbTemp = computeCondProbFast(normProbDistCalc, 1.0, aveNormTS, durationYears/aveCondRecurInterval, aperiodicity, true);
							extrapolated = true;
						}
						sumCondProbGain += (condProbTemp/expNum)*relProbForTimeSinceLast; // including expNum here has no influence on result
						totWeight += relProbForTimeSinceLast;
				
// DEBUGGING
//if(fltSysRupIndex==441381) {
//	System.out.println(
//		aveNormTimeSinceLastEventWhereKnown+"\t"+
//		condRecurIntWhereUnknown+"\t"+
//		(float)normTimeSinceWhereUnknownOption+"\t"+
//		relProbForTimeSinceLast+"\t"+
//		(condProbTemp/expNum)+"\t"+
//		aveNormTS+"\t"+
//		aveCondRecurInterval+"\t"+
//		durationYears+"\t"+
//		condProbTemp+"\t"+
//		expNum+"\t"+
//		aperiodicity+"\t"+
//		histOpenInterval);
//}

					}
				}
			} else {	// average date of last event
				for (int i=0;i<normCDF.size();i++) {
					double timeSinceYears = normCDF.getX(i)*condRecurIntWhereUnknown;
					// this is the probability of the date of last event (not considering hist open interval)
					double relProbForTimeSinceLast = 1.0-normCDF.getY(i);

					if (timeSinceYears>=histOpenInterval && relProbForTimeSinceLast>1e-15) {
						// average the time since last between known and unknown sections
						double aveTimeSinceLast = (timeSinceYears*areaWithOutDateOfLast + aveTimeSinceLastWhereKnownYears*totRupAreaWithDateOfLast)/totRupArea;
						double condProbTemp = computeCondProbFast(normProbDistCalc, aveCondRecurInterval, aveTimeSinceLast, durationYears, aperiodicity, false);
						if(Double.isNaN(condProbTemp) && extrapolateCondProbs) {
							condProbTemp = computeCondProbFast(normProbDistCalc, aveCondRecurInterval, aveTimeSinceLast, durationYears, aperiodicity, true);
							extrapolated = true;
						}
						sumCondProbGain += (condProbTemp/expNum)*relProbForTimeSinceLast;
						totWeight += relProbForTimeSinceLast;
					}
				}	
			}
			
			if(totWeight>0) {
				probGain = sumCondProbGain/totWeight;
				condProb = probGain*expNum;

//// DEBUGGING				
//if(fltSysRupIndex==482173) {
//	System.out.println("NEW HERE2:\t"+aperiodicity+"\t"+durationYears+"\t"+aveCondRecurInterval+"\t"+probGain+"\t"+sumCondProbGain+"\t"+totWeight);
//}

				Preconditions.checkState(probGain >= 0d, "Bad probGain=%s where some (but not all) sections have date of last.\n"
						+ "\tsumCondProbGain=%s\ttotWeight=%s\n"
						+ "\tdurationYears=%s\texpNum=%s\tfractAreaWith=%s\taperiodicity=%s",
						probGain, sumCondProbGain, totWeight, durationYears, expNum, (float)fractAreaWithDateOfLast, aperiodicity);
			} else {
				// deal with case where there was no viable time since last (model implies it definitely should have
				// occurred in hist open interval); use exactly historic open interval
//	if (totWeight<=0) throw new RuntimeException("Finally got here - note how this happened");
				if (aveNormTimeSinceLast) {
					double normTimeSinceYearsUnknown = histOpenInterval/condRecurIntWhereUnknown;
					double aveNormTS = (normTimeSinceYearsUnknown*areaWithOutDateOfLast + aveNormTimeSinceLastEventWhereKnown*totRupAreaWithDateOfLast)/totRupArea;
					condProb = computeCondProbFast(normProbDistCalc, 1.0, aveNormTS, durationYears/aveCondRecurInterval, aperiodicity, false);
					if(Double.isNaN(condProb) && extrapolateCondProbs) {
						condProb = computeCondProbFast(normProbDistCalc, 1.0, aveNormTS, durationYears/aveCondRecurInterval, aperiodicity, true);
						extrapolated = true;
					}
					probGain = condProb/expNum;
					Preconditions.checkState(probGain > 0d, "Bad probGain=%s where some (but not all) sections have date of last.\n"
							+ "\tcondProb=%s\texpNum=%s\tnormTimeSinceYearsUnknown=%s\taveNormTS=%s\n"
						+ "\tdurationYears=%s\texpNum=%s",
							probGain, condProb, expNum, normTimeSinceYearsUnknown, aveNormTS, durationYears, expNum);
				} else {
					double aveTimeSinceLast = (histOpenInterval*areaWithOutDateOfLast + aveTimeSinceLastWhereKnownYears*totRupAreaWithDateOfLast)/totRupArea;
					condProb = computeCondProbFast(normProbDistCalc, aveCondRecurInterval, aveTimeSinceLast, durationYears, aperiodicity, false);
					if(Double.isNaN(condProb) && extrapolateCondProbs) {
						condProb = computeCondProbFast(normProbDistCalc, aveCondRecurInterval, aveTimeSinceLast, durationYears, aperiodicity, true);
						extrapolated = true;
					}
					probGain = condProb/expNum;
					Preconditions.checkState(probGain > 0d, "Bad probGain=%s where some (but not all) sections have date of last.\n"
							+ "\tcondProb=%s\texpNum=%s\taveTimeSinceLast=%s\n"
						+ "\tdurationYears=%s\texpNum=%s",
							probGain, condProb, expNum, aveTimeSinceLast, durationYears, expNum);
				}
			}
		}
		
		// Convert to other gain types
		if(rupGainType == 1)
			probGain = condProb/(1-Math.exp(-expNum)); 
		else if(rupGainType==2)  // change to rate gain
			probGain = -Math.log(1-condProb)/expNum;

		// Override misleading aveTimeSinceLastWhereKnownYears (noted above)
		if(aveNormTimeSinceLast && !allSectionsHadDateOfLast)
			aveTimeSinceLastWhereKnownYears=Double.NaN;
		
		if (saveDebugInfo) {
			// csv file line
			String str = new String();
			str += fltSysRupIndex+",";
			str += probGain+",";
			str += condProb+",";
			str += fltSysRupSet.getMagForRup(fltSysRupIndex)+",";
			str += aveCondRecurInterval+",";
			str += condRecurIntWhereUnknown+",";
			str += aveTimeSinceLastWhereKnownYears+",";
			str += aveNormTimeSinceLastEventWhereKnown+",";
			str += totRupArea+",";
			str += totRupAreaWithDateOfLast+",";
			str += fractAreaWithDateOfLast+",";
			str += aperiodicity+",";// magDepAperiodicity.getAperForRupMag(rupMag)+",";
			str += rupSubSects.size()+",";
			str += extrapolated;
			this.debugString = str;
		
//// DEBUG
//if(fltSysRupIndex==482173) {
//	System.out.println("Rup 482173 debugString values:\n"+str+"\\n");
//}
			
		}
		
		if(Double.isNaN(probGain))
			throw new RuntimeException("probGain=NaN for fltSysRupIndex="+fltSysRupIndex);
		
		return probGain;
	}
	
	/**
	 * This computes average conditional recurrent intervals for each fault system rup
	 * (the recurrence interval assuming the rup is the next to occur), either by averaging
	 * section recurrence intervals (typeCalc=1) or by computing one over the average section
	 * rate (typeCalc=2), both are weighted by section area.
	 * 
	 * @param typeCalc - set as 1 to average RIs, 2 to average rates, 3 for max sect RI
	 * @return
	 */
	public double[] getAveCondRecurIntervalForFltSysRups() {
		double[] aveCondRecurIntervalForFltSysRups = cachedAveRupCondRecurIntervals;
		if (aveCondRecurIntervalForFltSysRups != null)
			return aveCondRecurIntervalForFltSysRups;
		synchronized (this) {
			if (cachedAveRupCondRecurIntervals == null) {
				cachedAveRupCondRecurIntervals = TimeDepUtils.computeAveCondRecurIntervalForFltSysRups(
						fltSysRupSet, sectlongTermPartRates, sectAreas,
						averagingTypeParam.getValue().isAveRI());
				aveCondRecurIntervalForFltSysRups = cachedAveRupCondRecurIntervals;
			}
		}
		return aveCondRecurIntervalForFltSysRups;
	}
	
	
	// TESTS FOR JAMIE - REMOVE WHEN DONE
	public void tempSetAveCondRecurIntervalForFltSysRups(double[] aveCondRecurIntervalForFltSysRups) {
		cachedAveRupCondRecurIntervals = aveCondRecurIntervalForFltSysRups;
	}
//	public void tempCheck() { // this should be greater than 1.0
//		double[] aveCondRecurIntervalForFltSysRups = TimeDepUtils.computeAveCondRecurIntervalForFltSysRups(
//				fltSysRupSet, sectlongTermPartRates, sectAreas,
//				averagingTypeParam.getValue().isAveRI());
//		double testRatio=0;
//		for(int r=0;r<aveCondRecurIntervalForFltSysRups.length;r++)
//			testRatio += (cachedAveRupCondRecurIntervals[r]/aveCondRecurIntervalForFltSysRups[r])/aveCondRecurIntervalForFltSysRups.length;
//		System.out.println("testRatio = "+testRatio);
//		System.exit(0);
//	}
	
	

	/**
	 * This is made fast by using a reference calculator (with a reference RI=1 year & aperiodicity), rather than
	 * redoing the calculation each time.
	 * 
	 * @param normProbDistCalc
	 * @param aveRecurIntervalYears
	 * @param aveTimeSinceLastYears
	 * @param durationYears
	 * @param aperiodicity
	 * @return
	 */
	static double computeCondProbFast(EqkProbDistCalc normProbDistCalc, double aveRecurIntervalYears,
			double aveTimeSinceLastYears, double durationYears, double aperiodicity, boolean extrapolate) {
		double newTimeSinceLast = aveTimeSinceLastYears/aveRecurIntervalYears;
		if(newTimeSinceLast<0 && newTimeSinceLast > -1e-10) // deal with slight zero cases
			newTimeSinceLast=0;
		double prob = normProbDistCalc.getCondProb(newTimeSinceLast, durationYears/aveRecurIntervalYears);

		if(Double.isNaN(prob) && extrapolate)
			prob = normProbDistCalc.findLastGoodCondProb(newTimeSinceLast, durationYears/aveRecurIntervalYears);
		return prob;
	}
	
	/**
	 * This computes average conditional recurrent interval using only sections that
	 * lack a date of last event, either by averaging section recurrence intervals 
	 * (aveRI_CalcType=true) or by computing one over the average section
	 * rate (aveRI_CalcType=false), both are weighted by section area.  Double.NaN is
	 * returned if all sections have a date of last event.
	 * 
	 * @param fltSysRupIndex
	 * @param aveRI_CalcType
	 * @param presentTimeMillis
	 * @return
	 */
	private double computeAveCondRecurIntForFltSysRupsWhereDateLastUnknown(int fltSysRupIndex, boolean aveRI_CalcType, long presentTimeMillis) {
		List<Integer> sectID_List = fltSysRupSet.getSectionsIndicesForRup(fltSysRupIndex);
		double ave=0, totArea=0;
		for(Integer sectID:sectID_List) {
			long dateOfLastMillis = sectDOLE[sectID];
			if(dateOfLastMillis == Long.MIN_VALUE || dateOfLastMillis > presentTimeMillis) {
				double area = sectAreas[sectID];
				totArea += area;
				// ave RIs or rates depending on which is set
				if(aveRI_CalcType)
					ave += area/sectlongTermPartRates[sectID];  // this one averages RIs; wt averaged by area
				else
					ave += sectlongTermPartRates[sectID]*area;  // this one averages rates; wt averaged by area					
			}
		}
		if(totArea == 0.0)
			return Double.NaN;
		else if(aveRI_CalcType)
			return ave/totArea;	// this one averages RIs
		else
			return 1.0/(ave/totArea); // this one averages rates
	}
	
	/**
	 * This is made fast by using a reference calculator (with a reference RI), rather than
	 * redoing the calculation each time.
	 * 
	 * @param normProbDistCalc
	 * @param aveRecurIntervalYears
	 * @param histOpenIntervalYears
	 * @param durationYears
	 * @param aperiodicity
	 * @return
	 */
	static double computeCondProbForUnknownDateOfLastFast(EqkProbDistCalc normProbDistCalc, double aveRecurIntervalYears,
			double histOpenIntervalYears, double durationYears, double aperiodicity) {
		return normProbDistCalc.getCondProbForUnknownTimeSinceLastEvent(
				durationYears/aveRecurIntervalYears, histOpenIntervalYears/aveRecurIntervalYears);	 
	}

	@Override
	public void parameterChange(ParameterChangeEvent event) {
		if (event.getParameter() == averagingTypeParam) {
			cachedAveRupCondRecurIntervals = null;
		}
		else if(event.getParameter() == ruptureGainTypeParam) {
			RuptureGainTypeOptions choice = ruptureGainTypeParam.getValue();
	        switch (choice) {
	            case U3:
	            	rupGainType = 0;
	                break;
	            case PROB:
	            	rupGainType = 1;
	                break;
	            case RATE:
	            	rupGainType = 2;
	                break;
	            default:
	                throw new RuntimeException("Invalid RuptureGainTypeOption: "+choice);
	        }
		}
	}

	@Override
	public ParameterList getAdjustableParameters() {
		if (params.isEmpty())
			return null;
		return params;
	}

	@Override
	public String getName() {
		return FSS_ProbabilityModels.UCERF3_METHOD.toString();
	}
	
	/*
	 * Aperiodicity convenience getters/setters
	 */
	
	/**
	 * Sets the AperiodicityModel choice via the models enum. Any model parameters can then be set on the underlying
	 * model by calling {@link #getAperiodicityModel()}.
	 * @param modelChoice
	 * @throws ConstraintException if the selected choice is not allowed
	 */
	public void setAperiodicityModelChoice(AperiodicityModels modelChoice) {
		aperiodicityParam.setEnumValue(modelChoice);
	}
	
	/**
	 * @return aperiodicity model choice, or null if it was set to an external custom value via
	 * {@link #setCustomAperiodicityModel(AperiodicityModel)}.
	 */
	public AperiodicityModels getAperiodicityModelChoice() {
		return aperiodicityParam.getEnumValue();
	}
	
	/**
	 * @return current aperiodicity model.
	 */
	public AperiodicityModel getAperiodicityModel() {
		return aperiodicityParam.getValue();
	}
	
	/**
	 * Sets a custom aperiodicity model to something not controlled by the built-in model enum.
	 * 
	 * @param model
	 */
	public void setCustomAperiodicityModel(AperiodicityModel model) {
		Preconditions.checkNotNull(model, "Passed in aperiodicity model cannot be null");
		aperiodicityParam.setValue(model);
	}
	
	/*
	 * Historical open interval convenience getters/setters
	 */
	
	/**
	 * Sets the historical open interval choice via the models enum. Any model parameters can then be set on the underlying
	 * model by calling {@link #getHistOpenInterval()}.
	 * @param modelChoice
	 * @throws ConstraintException if the selected choice is not allowed
	 */
	public void setHistOpenIntervalChoice(HistoricalOpenIntervals modelChoice) {
		histOpenIntervalParam.setEnumValue(modelChoice);
	}
	
	/**
	 * Sets a custom historical open interval model to something not controlled by the built-in model enum.
	 * 
	 * @param model
	 */
	public void setCustomHistOpenIntervalModel(HistoricalOpenInterval model) {
		Preconditions.checkNotNull(model, "Passed in historical open interval cannot be null");
		histOpenIntervalParam.setValue(model);
	}
	
	/**
	 * @return historical open interval choice, or null if it was set to an external custom value via
	 * {@link #setCustomHistOpenIntervalModel(HistoricalOpenInterval)}.
	 */
	public HistoricalOpenIntervals getHistOpenIntervalChoice() {
		return histOpenIntervalParam.getEnumValue();
	}
	
	/**
	 * @return current historical open interval model.
	 */
	public HistoricalOpenInterval getHistOpenInterval() {
		return histOpenIntervalParam.getValue();
	}
	
	/*
	 * Renewal model convenience getters/setters
	 */
	
	/**
	 * @return selected renewal model
	 */
	public RenewalModels getRenewalModelChoice() {
		return renewalModelParam.getValue();
	}
	
	/**
	 * Sets the renewal model choice to the passed in value
	 * @param modelChoice
	 */
	public void setRenewalModelChoice(RenewalModels modelChoice) {
		this.renewalModelParam.setValue(modelChoice);
	}
	
	/*
	 * Averaging type convenience getters/setters
	 */
	
	/**
	 * @return selected averaging type
	 */
	public BPTAveragingTypeOptions getAveragingTypeChoice() {
		return averagingTypeParam.getValue();
	}
	
	/**
	 * Sets the averaging type choice to the passed in value
	 * @param modelChoice
	 */
	public void setAveragingTypeChoice(BPTAveragingTypeOptions modelChoice) {
		this.averagingTypeParam.setValue(modelChoice);
	}
	
	/**
	 * Sets the rupture gain type choice to the passed in value
	 * @param rupGainChoice
	 */
	public void setRuptureGainTypeChoice(RuptureGainTypeOptions rupGainChoice) {
		this.ruptureGainTypeParam.setValue(rupGainChoice);
	}

	
	/**
	 * Enables storage of debug information for the most recent call to {@link #getProbabilityGain(int, long, double)},
	 * which can be accessed via {@link #getDebugString()}.
	 * 
	 * @param saveDebugInfo
	 */
	public void setSaveDebugInfo(boolean saveDebugInfo) {
		this.saveDebugInfo = saveDebugInfo;
	}
	
	/**
	 * Gets the most recent debug string; must first call {@link #setSaveDebugInfo(boolean)} to enable debugging.
	 * <p>
	 * This could eventually be turned into a class with all of the variables instead of a string representation
	 * if we end up wanting to use this.
	 * 
	 * @return debug string for most recent call to {@link #getProbabilityGain(int, long, double)}
	 * @throws IllegalStateException if debugging is disabled
	 * @see {@link UCERF3_ProbabilityModel#setSaveDebugInfo(boolean)}
	 */
	public String getDebugString() {
		Preconditions.checkState(saveDebugInfo);
		return debugString;
	}

	@Override
	protected void sectDOLE_Changed() {
		// called whenever DOLE changes; if we cache anything based on DOLE, we can intercept changes here
		// currently unneeded
		super.sectDOLE_Changed();
	}
	
	/**
	 * This writes out sectID, rate, areaKm, yrOfLast, dateOfLastEpoch,and name for section.
	 * @param outputDir
	 * @param fileName
	 * @param currentTimeMillis
	 */
	public void writeCurrentSectDataToCSV_File(File outputDir, String fileName) {		
		if(!outputDir.exists())
			outputDir.mkdir();
		File dataFile = new File(outputDir,fileName);
		try {
			FileWriter fileWriter = new FileWriter(dataFile);
			fileWriter.write("sectID,rate,areaKm,yrOfLast,dateOfLastEpoch,name\n");		
			
			for(int i=0; i<sectDOLE.length;i++) {
				double rate = sectlongTermPartRates[i];
				double areakm = sectAreas[i];  //  what units?
				String name = fltSysRupSet.getFaultSectionData(i).getName().replace(",", "");
				if(sectDOLE[i] != Long.MIN_VALUE) {
					double yrOfLast = DurationUnits.YEARS.fromMillis(sectDOLE[i])+1970.0;
					fileWriter.write(i+","+rate+","+areakm+","+yrOfLast+","+sectDOLE[i]+","+name+"\n");					
				}
				else {
					fileWriter.write(i+","+rate+","+areakm+",NA,NA,"+name+"\n");					
				}
			}
			fileWriter.close();			
		}catch(Exception e) {
			e.printStackTrace();
		}
	}

}
