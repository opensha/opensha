package org.opensha.sha.imr;

import static org.opensha.commons.util.DevStatus.*;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.apache.commons.lang3.ArrayUtils;
import org.opensha.commons.data.WeightedList;
import org.opensha.commons.data.WeightedValue;
import org.opensha.commons.geo.json.Feature;
import org.opensha.commons.param.event.ParameterChangeWarningListener;
import org.opensha.commons.util.DevStatus;
import org.opensha.commons.util.ExceptionUtils;
import org.opensha.commons.util.ServerPrefs;
import org.opensha.nshmp2.imr.NSHMP08_CEUS;
import org.opensha.nshmp2.imr.impl.AB2006_140_AttenRel;
import org.opensha.nshmp2.imr.impl.AB2006_200_AttenRel;
import org.opensha.nshmp2.imr.impl.Campbell_2003_AttenRel;
import org.opensha.nshmp2.imr.impl.FrankelEtAl_1996_AttenRel;
import org.opensha.nshmp2.imr.impl.SilvaEtAl_2002_AttenRel;
import org.opensha.nshmp2.imr.impl.SomervilleEtAl_2001_AttenRel;
import org.opensha.nshmp2.imr.impl.TP2005_AttenRel;
import org.opensha.nshmp2.imr.impl.ToroEtAl_1997_AttenRel;
import org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.gmc.NSHM27_GMMs;
import org.opensha.sha.imr.attenRelImpl.AS_1997_AttenRel;
import org.opensha.sha.imr.attenRelImpl.AS_2005_AttenRel;
import org.opensha.sha.imr.attenRelImpl.AS_2008_AttenRel;
import org.opensha.sha.imr.attenRelImpl.Abrahamson_2000_AttenRel;
import org.opensha.sha.imr.attenRelImpl.AfshariStewart_2016_AttenRel;
import org.opensha.sha.imr.attenRelImpl.BA_2006_AttenRel;
import org.opensha.sha.imr.attenRelImpl.BA_2008_AttenRel;
import org.opensha.sha.imr.attenRelImpl.BC_2004_AttenRel;
import org.opensha.sha.imr.attenRelImpl.BJF_1997_AttenRel;
import org.opensha.sha.imr.attenRelImpl.BS_2003_AttenRel;
import org.opensha.sha.imr.attenRelImpl.CB_2003_AttenRel;
import org.opensha.sha.imr.attenRelImpl.CB_2006_AttenRel;
import org.opensha.sha.imr.attenRelImpl.CB_2008_AttenRel;
import org.opensha.sha.imr.attenRelImpl.CS_2005_AttenRel;
import org.opensha.sha.imr.attenRelImpl.CY_2006_AttenRel;
import org.opensha.sha.imr.attenRelImpl.CY_2008_AttenRel;
import org.opensha.sha.imr.attenRelImpl.Campbell_1997_AttenRel;
import org.opensha.sha.imr.attenRelImpl.DahleEtAl_1995_AttenRel;
import org.opensha.sha.imr.attenRelImpl.Field_2000_AttenRel;
import org.opensha.sha.imr.attenRelImpl.GouletEtAl_2006_AttenRel;
import org.opensha.sha.imr.attenRelImpl.JointRuptureExperimentalIMR;
import org.opensha.sha.imr.attenRelImpl.McVerryetal_2000_AttenRel;
import org.opensha.sha.imr.attenRelImpl.NGAWest_2014_Averaged_AttenRel;
import org.opensha.sha.imr.attenRelImpl.NGAWest_2014_Averaged_AttenRel.NGAWest_2014_Averaged_AttenRel_NoIdriss;
import org.opensha.sha.imr.attenRelImpl.NGA_2008_Averaged_AttenRel;
import org.opensha.sha.imr.attenRelImpl.NGA_2008_Averaged_AttenRel_NoAS;
import org.opensha.sha.imr.attenRelImpl.NSHMP_2008_CA;
import org.opensha.sha.imr.attenRelImpl.SEA_1999_AttenRel;
import org.opensha.sha.imr.attenRelImpl.SadighEtAl_1997_AttenRel;
import org.opensha.sha.imr.attenRelImpl.ShakeMap_2003_AttenRel;
import org.opensha.sha.imr.attenRelImpl.SiteSpecific_2006_AttenRel;
import org.opensha.sha.imr.attenRelImpl.USGS_Combined_2004_AttenRel;
import org.opensha.sha.imr.attenRelImpl.WC94_DisplMagRel;
import org.opensha.sha.imr.attenRelImpl.ZhaoEtAl_2006_AttenRel;
import org.opensha.sha.imr.attenRelImpl.SA_InterpolatedWrapperAttenRel.InterpolatedBA_2008_AttenRel;
import org.opensha.sha.imr.attenRelImpl.ngaw2.NGAW2_Wrappers.ASK_2014_Wrapper;
import org.opensha.sha.imr.attenRelImpl.ngaw2.NGAW2_Wrappers.BSSA_2014_Wrapper;
import org.opensha.sha.imr.attenRelImpl.ngaw2.NGAW2_Wrappers.CB_2014_Wrapper;
import org.opensha.sha.imr.attenRelImpl.ngaw2.NGAW2_Wrappers.CY_2014_Wrapper;
import org.opensha.sha.imr.attenRelImpl.ngaw2.NGAW2_Wrappers.GK_2014_Wrapper;
import org.opensha.sha.imr.attenRelImpl.ngaw2.NGAW2_Wrappers.Idriss_2014_Wrapper;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper.Options;
import org.opensha.sha.imr.mod.ModAttenuationRelationship;
import org.opensha.sha.imr.mod.impl.stewartSiteSpecific.StewartAfshariGoulet2017NonergodicGMPE;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Preconditions;

import org.opensha.nshmp.shaded.gmm.NshmpGmm;
import org.opensha.nshmp.shaded.gmm.NshmpGmm.Type;

/**
 * This <code>enum</code> supplies references to
 * <code>AttenuationRelationship</code> implementations. Each reference can
 * return instances of the <code>AttenuationRelationship</code> it represents as
 * well as limited metadata such as the IMR's name and development status.
 * Static methods are provided to facilitate retrieval of specific
 * <code>Set</code>s of references and <code>List</code>s of instances.
 * 
 * @author Peter Powers
 * @version $Id: AttenRelRef.java 11385 2016-08-24 22:40:54Z kmilner $
 */
public enum AttenRelRef implements AttenRelSupplier {

	// PRODUCTION
	
	ASK_2014(org.opensha.sha.imr.attenRelImpl.ngaw2.ASK_2014.NAME,
			org.opensha.sha.imr.attenRelImpl.ngaw2.ASK_2014.SHORT_NAME, PRODUCTION, ASK_2014_Wrapper::new),
	
	BSSA_2014(org.opensha.sha.imr.attenRelImpl.ngaw2.BSSA_2014.NAME,
			org.opensha.sha.imr.attenRelImpl.ngaw2.BSSA_2014.SHORT_NAME, PRODUCTION, BSSA_2014_Wrapper::new),
	
	CB_2014(org.opensha.sha.imr.attenRelImpl.ngaw2.CB_2014.NAME,
			org.opensha.sha.imr.attenRelImpl.ngaw2.CB_2014.SHORT_NAME, PRODUCTION, CB_2014_Wrapper::new),
	
	CY_2014(org.opensha.sha.imr.attenRelImpl.ngaw2.CY_2014.NAME,
			org.opensha.sha.imr.attenRelImpl.ngaw2.CY_2014.SHORT_NAME, PRODUCTION, CY_2014_Wrapper::new),
	
	IDRISS_2014(org.opensha.sha.imr.attenRelImpl.ngaw2.Idriss_2014.NAME,
			org.opensha.sha.imr.attenRelImpl.ngaw2.Idriss_2014.SHORT_NAME, PRODUCTION, Idriss_2014_Wrapper::new),
	
	NGAWest_2014_AVG(NGAWest_2014_Averaged_AttenRel.NAME, NGAWest_2014_Averaged_AttenRel.SHORT_NAME, PRODUCTION,
			NGAWest_2014_Averaged_AttenRel::new),
	
	NGAWest_2014_AVG_NOIDRISS(NGAWest_2014_Averaged_AttenRel_NoIdriss.NAME,
			NGAWest_2014_Averaged_AttenRel_NoIdriss.SHORT_NAME, PRODUCTION,
			NGAWest_2014_Averaged_AttenRel_NoIdriss::new),

	/** [NGA] Campbell & Bozorgnia (2008) */
	CB_2008(CB_2008_AttenRel.NAME, CB_2008_AttenRel.SHORT_NAME, PRODUCTION, CB_2008_AttenRel::new),

	/** [NGA] Boore & Atkinson (2008) */
	BA_2008(BA_2008_AttenRel.NAME, BA_2008_AttenRel.SHORT_NAME, PRODUCTION, BA_2008_AttenRel::new),

	/** [NGA] Abrahamson & Silva (2008) */
	AS_2008(AS_2008_AttenRel.NAME, AS_2008_AttenRel.SHORT_NAME, PRODUCTION, AS_2008_AttenRel::new),

	/** [NGA] Chiou & Youngs (2008) */
	CY_2008(CY_2008_AttenRel.NAME, CY_2008_AttenRel.SHORT_NAME, PRODUCTION, CY_2008_AttenRel::new),

	/** Goulet et al. (2006) */
	GOULET_2006(GouletEtAl_2006_AttenRel.NAME, GouletEtAl_2006_AttenRel.SHORT_NAME, PRODUCTION,
			GouletEtAl_2006_AttenRel::new),

	/** Zhao et al. (2006) */
	ZHAO_2006(ZhaoEtAl_2006_AttenRel.NAME, ZhaoEtAl_2006_AttenRel.SHORT_NAME, PRODUCTION, ZhaoEtAl_2006_AttenRel::new),

	/** Choi & Stewart (2005) */
	CS_2005(CS_2005_AttenRel.NAME, CS_2005_AttenRel.SHORT_NAME, PRODUCTION, CS_2005_AttenRel::new),

	/** Bazzuro & Cornell (2004) */
	BC_2004(BC_2004_AttenRel.NAME, BC_2004_AttenRel.SHORT_NAME, PRODUCTION, BC_2004_AttenRel::new),

	/** USGS combined */
	USGS_2004_COMBO(USGS_Combined_2004_AttenRel.NAME, USGS_Combined_2004_AttenRel.SHORT_NAME, PRODUCTION,
			USGS_Combined_2004_AttenRel::new),

	/** Baturay & Stewart (2003) */
	BS_2003(BS_2003_AttenRel.NAME, BS_2003_AttenRel.SHORT_NAME, PRODUCTION, BS_2003_AttenRel::new),

	/** Campbell & Bozorgnia (2003) */
	CB_2003(CB_2003_AttenRel.NAME, CB_2003_AttenRel.SHORT_NAME, PRODUCTION, CB_2003_AttenRel::new),

	/** ShakeMap */
	SHAKE_2003(ShakeMap_2003_AttenRel.NAME, ShakeMap_2003_AttenRel.SHORT_NAME, PRODUCTION, ShakeMap_2003_AttenRel::new),

	/** Field (2000) */
	FIELD_2000(Field_2000_AttenRel.NAME, Field_2000_AttenRel.SHORT_NAME, PRODUCTION, Field_2000_AttenRel::new),
	/** Abrahamson (2000) */
	ABRAHAM_2000(Abrahamson_2000_AttenRel.NAME, Abrahamson_2000_AttenRel.SHORT_NAME, PRODUCTION,
			Abrahamson_2000_AttenRel::new),
	/** McVerry et al. (2000) */
	MCVERRY_2000(McVerryetal_2000_AttenRel.NAME, McVerryetal_2000_AttenRel.SHORT_NAME, PRODUCTION,
			McVerryetal_2000_AttenRel::new),

	/** Sadigh et al. (1999) */
	SADIGH_1999(SEA_1999_AttenRel.NAME, SEA_1999_AttenRel.SHORT_NAME, PRODUCTION, SEA_1999_AttenRel::new),

	/** Abrahmson and Silva (1997) */
	AS_1997(AS_1997_AttenRel.NAME, AS_1997_AttenRel.SHORT_NAME, PRODUCTION, AS_1997_AttenRel::new),

	/** Boore, Joyner & Fumal (1997) */
	BJF_1997(BJF_1997_AttenRel.NAME, BJF_1997_AttenRel.SHORT_NAME, PRODUCTION, BJF_1997_AttenRel::new),

	/** Campbell (1997) */
	CAMPBELL_1997(Campbell_1997_AttenRel.NAME, Campbell_1997_AttenRel.SHORT_NAME, PRODUCTION,
			Campbell_1997_AttenRel::new),
	/** Sadigh et al. (1997) */
	SADIGH_1997(SadighEtAl_1997_AttenRel.NAME, SadighEtAl_1997_AttenRel.SHORT_NAME, PRODUCTION,
			SadighEtAl_1997_AttenRel::new),

	/** Dahle et al. (1995) */
	DAHLE_1995(DahleEtAl_1995_AttenRel.NAME, DahleEtAl_1995_AttenRel.SHORT_NAME, PRODUCTION,
			DahleEtAl_1995_AttenRel::new),
	
	NON_ERGODIC_2016(StewartAfshariGoulet2017NonergodicGMPE.NAME, StewartAfshariGoulet2017NonergodicGMPE.SHORT_NAME,
			PRODUCTION, StewartAfshariGoulet2017NonergodicGMPE::new),
	
	USGS_NSHM23_ACTIVE("USGS NSHM23 Active Crustal",
			"NSHM23-Active", PRODUCTION, listener -> {
			WeightedList<NshmpGmm> fallback = WeightedList.evenlyWeighted(NshmpGmm.TOTAL_TREE_CONUS_ACTIVE_CRUST_2023);
			List<String> featurePaths = List.of(
					"/data/imr/nshm23_imr_regions/bay-area-alt-basin.geojson",
					"/data/imr/nshm23_imr_regions/los-angeles-cybershake.geojson");
			List<Feature> overrideFeatures = featurePaths.stream().map(S->{
				InputStream stream = NSHMP_GMM_Wrapper.class.getResourceAsStream(S);
				Preconditions.checkNotNull(stream, "Could not locate %s", S);
				InputStreamReader reader = new InputStreamReader(stream);
				Preconditions.checkNotNull(reader, "Could not build reader for %s", S);
				try {
					return Feature.read(reader);
				} catch (IOException e) {
					throw ExceptionUtils.asRuntimeException(e);
				}
			}).toList();
			return NSHMP_GMM_Wrapper.loadRegionalOverrides(fallback, overrideFeatures, Type.ACTIVE_CRUST,
					Options.minimal("USGS NSHM23 Active Crustal", "NSHM23-Active").withWarningListener(listener));
		}),

	// the CPA versions take care of regionalization; they are the same as the non CPA version if zSed is ommitted
	USGS_NSHM23_STABLE_R1(NshmpGmm.TOTAL_TREE_CONUS_STABLE_CRUST_2023_R1_CPA, "USGS NSHM23-R1 Stable Crustal",
			"NSHM23-Stable-R1", PRODUCTION),

	// the CPA versions take care of regionalization; they are the same as the non CPA version if zSed is ommitted
	USGS_NSHM23_STABLE_R2(NshmpGmm.TOTAL_TREE_CONUS_STABLE_CRUST_2023_R2_CPA, "USGS NSHM23-R2 Stable Crustal",
			"NSHM23-Stable-R2", PRODUCTION),

	USGS_NSHM23_INTERFACE("USGS NSHM23 Interface",
			"NSHM23-Interface", PRODUCTION, listener -> {
			WeightedList<NshmpGmm> fallback = WeightedList.evenlyWeighted(NshmpGmm.TOTAL_TREE_CONUS_INTERFACE_2023);
			List<String> featurePaths = List.of(
					"/data/imr/nshm23_imr_regions/seattle-m9.geojson");
			List<Feature> overrideFeatures = featurePaths.stream().map(path -> {
				InputStream stream = NSHMP_GMM_Wrapper.class.getResourceAsStream(path);
				Preconditions.checkNotNull(stream, "Could not locate %s", path);
				InputStreamReader reader = new InputStreamReader(stream);
				Preconditions.checkNotNull(reader, "Could not build reader for %s", path);
				try {
					return Feature.read(reader);
				} catch (IOException e) {
					throw ExceptionUtils.asRuntimeException(e);
				}
			}).toList();
			return NSHMP_GMM_Wrapper.loadRegionalOverrides(fallback, overrideFeatures, Type.SUBDUCTION_INTERFACE,
					Options.minimal("USGS NSHM23 Interface", "NSHM23-Interface").withWarningListener(listener));
		}),

	USGS_NSHM23_INTRASLAB("USGS NSHM23 Intraslab",
			"NSHM23-Slab", PRODUCTION, listener -> {
			WeightedList<NshmpGmm> fallback = WeightedList.evenlyWeighted(NshmpGmm.TOTAL_TREE_CONUS_INTRASLAB_2023);
			List<String> featurePaths = List.of(
					"/data/imr/nshm23_imr_regions/seattle-m9.geojson");
			List<Feature> overrideFeatures = featurePaths.stream().map(path -> {
				InputStream stream = NSHMP_GMM_Wrapper.class.getResourceAsStream(path);
				Preconditions.checkNotNull(stream, "Could not locate %s", path);
				InputStreamReader reader = new InputStreamReader(stream);
				Preconditions.checkNotNull(reader, "Could not build reader for %s", path);
				try {
					return Feature.read(reader);
				} catch (IOException e) {
					throw ExceptionUtils.asRuntimeException(e);
				}
			}).toList();
			return NSHMP_GMM_Wrapper.loadRegionalOverrides(fallback, overrideFeatures, Type.SUBDUCTION_SLAB,
					Options.minimal("USGS NSHM23 Intraslab", "NSHM23-Slab").withWarningListener(listener));
		}),
	
	USGS_PRVI_ACTIVE(NshmpGmm.TOTAL_TREE_PRVI_ACTIVE_CRUST_2025, "USGS PRVI25 Active Crustal",
			"PRVI25-Active", PRODUCTION),
	
	USGS_PRVI_INTERFACE(NshmpGmm.TOTAL_TREE_PRVI_INTERFACE_2025, "USGS PRVI25 Interface",
			"PRVI25-Interface", PRODUCTION),
	
	USGS_PRVI_SLAB(NshmpGmm.TOTAL_TREE_PRVI_INTRASLAB_2025, "USGS PRVI25 Intraslab", "PRVI25-Intraslab", PRODUCTION),

	// DEVELOPMENT
	
	WRAPPED_ASK_2014(NshmpGmm.ASK_14_BASE, "NSHMP-Haz ASK (2014) Base", "WrapedASK2014", DEVELOPMENT),
	
	WRAPPED_BSSA_2014(NshmpGmm.BSSA_14_BASE, "NSHMP-Haz BSSA (2014) Base", "WrapedBSSA2014", DEVELOPMENT),
	
	WRAPPED_NGAW2_NoIDR("NSHMP-Haz NGA-W2 (2014) Base (excl. Idriss)",
			"WrappedNGAW2-NoIdr", PRODUCTION, listener -> {
			WeightedList<NshmpGmm> gmms = WeightedList.of(
					NshmpGmm.ASK_14_BASE, 0.25,
					NshmpGmm.BSSA_14_BASE, 0.25,
					NshmpGmm.CB_14_BASE, 0.25,
					NshmpGmm.CY_14_BASE, 0.25);
			Options options = Options.minimal("NSHMP-Haz NGA-W2 (2014) Base (excl. Idriss)", "WrappedNGAW2-NoIdr")
					.withWarningListener(listener);
			return new NSHMP_GMM_Wrapper.WeightedCombination(gmms, options);
		}),
	
	AG_2020_GLOBAL_INTERFACE(NshmpGmm.AG_20_GLOBAL_INTERFACE, "AG (2020) Global Interface", "AG2020", DEVELOPMENT),
	
	PSBAH_2020_GLOBAL_INTERFACE(NshmpGmm.PSBAH_20_GLOBAL_INTERFACE, "PSBAH (2020) Global Interface",
			"PSBAH2020-Interface", DEVELOPMENT),
	
	PSBAH_2020_GLOBAL_SLAB(NshmpGmm.PSBAH_20_GLOBAL_SLAB, "PSBAH (2020) Global Slab", "PSBAH2020-Slab", DEVELOPMENT),
	
	ATKINSON_2010_CALDERA("Atkinson (2010) Caldera", "Atkinson2010-Caldera", DEVELOPMENT,
			listener -> new NSHMP_GMM_Wrapper.Single(NshmpGmm.ATKINSON_10_CALDERA,
					Options.minimal("Atkinson (2010) Caldera", "Atkinson2010-Caldera").withWarningListener(listener)) {
				@Override
				public TectonicRegionType getTRT() {
					return TectonicRegionType.VOLCANIC;
				}
			}),

	USGS_HAWAII_2021_SHALLOW("USGS Hawaii 2021 Shallow", "USGS-Hawaii-2021-Shallow", DEVELOPMENT,
			listener -> new NSHMP_GMM_Wrapper.Single(NshmpGmm.COMBINED_HAWAII_2021_SHALLOW,
					Options.minimal("USGS Hawaii 2021 Shallow", "USGS-Hawaii-2021-Shallow")
							.withWarningListener(listener)) {
				@Override
				public TectonicRegionType getTRT() {
					return TectonicRegionType.VOLCANIC;
				}
			}),

	/** Interpolation between periods using BA. */
	BA_2008_INTERP(InterpolatedBA_2008_AttenRel.NAME, InterpolatedBA_2008_AttenRel.SHORT_NAME, DEVELOPMENT,
			InterpolatedBA_2008_AttenRel::new),

	/** Average of 4 NGA's. */
	NGA_2008_4AVG(NGA_2008_Averaged_AttenRel.NAME, NGA_2008_Averaged_AttenRel.SHORT_NAME, DEVELOPMENT,
			NGA_2008_Averaged_AttenRel::new),

	/** Average of 3 NGA's. */
	NGA_2008_3AVG(NGA_2008_Averaged_AttenRel_NoAS.NAME, NGA_2008_Averaged_AttenRel_NoAS.SHORT_NAME, DEVELOPMENT,
			NGA_2008_Averaged_AttenRel_NoAS::new),

	/** Average of 3 NGA's used in the 20008 NSHMP */
	NSHMP_2008(NSHMP_2008_CA.NAME, NSHMP_2008_CA.SHORT_NAME, DEVELOPMENT, NSHMP_2008_CA::new),

	/** Multiple weighted attenuation relationships used in 20008 CEUS NSHMP */
	NSHMP_2008_CEUS(NSHMP08_CEUS.NAME, NSHMP08_CEUS.SHORT_NAME, ERROR,
			ignored -> new NSHMP08_CEUS()), // TODO set to error, see ticket #435

	/** Atkinson and Booore (2006) with 140bar stress drop. For NSHMP CEUS. */
	AB_2006_140(AB2006_140_AttenRel.NAME, AB2006_140_AttenRel.SHORT_NAME, DEVELOPMENT, AB2006_140_AttenRel::new),

	/** Atkinson and Booore (2006) with 140bar stress drop. For NSHMP CEUS. */
	AB_2006_200(AB2006_200_AttenRel.NAME, AB2006_200_AttenRel.SHORT_NAME, DEVELOPMENT, AB2006_200_AttenRel::new),

	/** Campbell CEUS (2003). For NSHMP CEUS. */
	CAMPBELL_2003(Campbell_2003_AttenRel.NAME, Campbell_2003_AttenRel.SHORT_NAME, DEVELOPMENT,
			Campbell_2003_AttenRel::new),

	/** Frankel et al. (1996). For NSHMP CEUS. */
	FEA_1996(FrankelEtAl_1996_AttenRel.NAME, FrankelEtAl_1996_AttenRel.SHORT_NAME, ERROR,
			FrankelEtAl_1996_AttenRel::new), // TODO set to error because of ticket #366

	/** Somerville et al. (2001). For NSHMP CEUS. */
	SOMERVILLE_2001(SomervilleEtAl_2001_AttenRel.NAME, SomervilleEtAl_2001_AttenRel.SHORT_NAME, DEVELOPMENT,
			SomervilleEtAl_2001_AttenRel::new),

	/** Silva et al. (2002). For NSHMP CEUS. */
	SILVA_2002(SilvaEtAl_2002_AttenRel.NAME, SilvaEtAl_2002_AttenRel.SHORT_NAME, DEVELOPMENT,
			SilvaEtAl_2002_AttenRel::new),

	/** Toro et al. (1997). For NSHMP CEUS. */
	TORO_1997(ToroEtAl_1997_AttenRel.NAME, ToroEtAl_1997_AttenRel.SHORT_NAME, DEVELOPMENT, ToroEtAl_1997_AttenRel::new),

	/** Tavakoli and Pezeshk (2005). For NSHMP CEUS. */
	TP_2005(TP2005_AttenRel.NAME, TP2005_AttenRel.SHORT_NAME, DEVELOPMENT, TP2005_AttenRel::new),
	
	// Look up the models at instance creation because NSHM27_GMMs also refers to these constants.
	USGS_NSHM27_ACTIVE("USGS NSHM27 Active (global, temporary)", "NSHM27-Active-Temp", DEVELOPMENT,
			listener -> new NSHMP_GMM_Wrapper.Single(NSHM27_GMMs.ACTIVE_GMM,
					Options.minimal("USGS NSHM27 Active (global, temporary)", "NSHM27-Active-Temp")
							.withWarningListener(listener))),

	USGS_NSHM27_INTERFACE("USGS NSHM27 Interface (global, temporary)", "NSHM27-Interface-Temp", DEVELOPMENT,
			listener -> new NSHMP_GMM_Wrapper.Single(NSHM27_GMMs.INTERFACE_GMM,
					Options.minimal("USGS NSHM27 Interface (global, temporary)", "NSHM27-Interface-Temp")
							.withWarningListener(listener))),

	USGS_NSHM27_SLAB("USGS NSHM27 Intraslab (global, temporary)", "NSHM27-Intraslab-Temp", DEVELOPMENT,
			listener -> new NSHMP_GMM_Wrapper.Single(NSHM27_GMMs.SLAB_GMM,
					Options.minimal("USGS NSHM27 Intraslab (global, temporary)", "NSHM27-Intraslab-Temp")
							.withWarningListener(listener))),

	// EXPERIMENTAL
	
	GK_2014(org.opensha.sha.imr.attenRelImpl.ngaw2.GK_2014.NAME,
			org.opensha.sha.imr.attenRelImpl.ngaw2.GK_2014.SHORT_NAME, EXPERIMENTAL, GK_2014_Wrapper::new),
	
	MOD_ATTEN_REL(ModAttenuationRelationship.NAME, ModAttenuationRelationship.SHORT_NAME, EXPERIMENTAL,
			ModAttenuationRelationship::new),
	
	AFSHARI_STEWART_2016(AfshariStewart_2016_AttenRel.NAME, AfshariStewart_2016_AttenRel.SHORT_NAME, EXPERIMENTAL,
			AfshariStewart_2016_AttenRel::new),
	
	JOINT_RUP_EXPERIMENTAL(JointRuptureExperimentalIMR.NAME, JointRuptureExperimentalIMR.SHORT_NAME, EXPERIMENTAL,
			ignored -> new JointRuptureExperimentalIMR()),

	// DEPRECATED

	/** [NGA prelim] Campbell & Bozorgnia (2008) */
	CB_2006(CB_2006_AttenRel.NAME, CB_2006_AttenRel.SHORT_NAME, DEPRECATED, CB_2006_AttenRel::new),

	/** [NGA prelim] Boore & Atkinson (2008) */
	BA_2006(BA_2006_AttenRel.NAME, BA_2006_AttenRel.SHORT_NAME, DEPRECATED, BA_2006_AttenRel::new),

	/** [NGA prelim] Abrahamson & Silva (2008) */
	AS_2005(AS_2005_AttenRel.NAME, AS_2005_AttenRel.SHORT_NAME, DEPRECATED, AS_2005_AttenRel::new),

	/** [NGA prelim] Chiou & Youngs (2008) */
	CY_2006(CY_2006_AttenRel.NAME, CY_2006_AttenRel.SHORT_NAME, DEPRECATED, CY_2006_AttenRel::new),

	/** Site specific model */
	SITESPEC_2006(SiteSpecific_2006_AttenRel.NAME, SiteSpecific_2006_AttenRel.SHORT_NAME, DEPRECATED,
			SiteSpecific_2006_AttenRel::new),

	/** Wells & Coppersmith (1994) displacement model */
	WC_1994(WC94_DisplMagRel.NAME, WC94_DisplMagRel.SHORT_NAME, DEPRECATED, WC94_DisplMagRel::new);

	private final Function<ParameterChangeWarningListener, ? extends ScalarIMR> factory;
	private final String name;
	private final String shortName;
	private final DevStatus status;

	private AttenRelRef(String name, String shortName, DevStatus status,
			Function<ParameterChangeWarningListener, ? extends ScalarIMR> factory) {
		this.name = name;
		this.shortName = shortName;
		this.status = status;
		this.factory = factory;
	}

	private AttenRelRef(NshmpGmm gmm, String name, String shortName, DevStatus status) {
		this(gmm, false, name, shortName, status);
	}

	private AttenRelRef(NshmpGmm gmm, boolean parameterize, String name, String shortName,
			DevStatus status) {
		this(name, shortName, status,
				listener -> new NSHMP_GMM_Wrapper.Single(gmm,
						new Options(name, shortName, parameterize, null, listener)));
	}

	@Override
	public String toString() {
		return name;
	}
	
	public String getName() {
		return name;
	}
	
	public String getShortName() {
		return shortName;
	}

	/**
	 * Returns the development status of the referenced
	 * <code>AttenuationRelationship</code>.
	 * @return the development status
	 */
	public DevStatus status() {
		return status;
	}

	/**
	 * Convenience method to return references for all
	 * <code>AttenuationRelationship</code> implementations that are currently
	 * production quality (i.e. fully tested and documented), under development,
	 * or experimental. The <code>Set</code> of references returned does not
	 * include deprecated references.
	 * @return reference <code>Set</code> of all non-deprecated
	 *         <code>AttenuationRelationship</code>s
	 * @see DevStatus
	 */
	public static Set<AttenRelRef> getAll() {
		return get(PRODUCTION, DEVELOPMENT, EXPERIMENTAL);
	}

	/**
	 * Convenience method to return references for all
	 * <code>AttenuationRelationship</code> implementations that should be
	 * included in applications with the given ServerPrefs. Production
	 * applications only include production IMRs, and development applications
	 * include everything but deprecated IMRs.
	 * 
	 * @param prefs <code>ServerPrefs</code> instance for which IMRs should be
	 *        selected
	 * @return
	 */
	public static Set<AttenRelRef> get(ServerPrefs prefs) {
		if (prefs == ServerPrefs.DEV_PREFS)
			return get(PRODUCTION, DEVELOPMENT, EXPERIMENTAL);
		else if (prefs == ServerPrefs.PRODUCTION_PREFS)
			return get(PRODUCTION);
		else
			throw new IllegalArgumentException(
				"Unknown ServerPrefs instance: " + prefs);
	}

	/**
	 * Convenience method to return references to
	 * <code>AttenuationRelationship</code> implementations at the specified
	 * levels of development.
	 * @param stati the development level(s) of the
	 *        <code>AttenuationRelationship</code> references to be retrieved
	 * @return a <code>Set</code> of <code>AttenuationRelationship</code>
	 *         references
	 * @see DevStatus
	 */
	public static Set<AttenRelRef> get(DevStatus... stati) {
		EnumSet<AttenRelRef> ariSet = EnumSet.allOf(AttenRelRef.class);
		for (AttenRelRef ari : ariSet) {
			if (!ArrayUtils.contains(stati, ari.status)) ariSet.remove(ari);
		}
		return ariSet;
	}

	/**
	 * Returns a <code>List</code> of <code>AttenuationRelationship</code>
	 * instances that are currently production quality (i.e. fully tested and
	 * documented), under development, or experimental. The list of
	 * <code>AttenuationRelationship</code>s returned does not include
	 * deprecated implementations.
	 * @param listener to initialize instances with; may be <code>null</code>
	 * @param sorted whether to sort the list by name
	 * @return a <code>List</code> of all non-deprecated
	 *         <code>AttenuationRelationship</code>s
	 */
	public static List<ScalarIMR> instanceList(
			ParameterChangeWarningListener listener, boolean sorted) {
		return buildInstanceList(getAll(), listener, sorted);
	}

	/**
	 * Returns a <code>List</code> of <code>AttenuationRelationship</code>
	 * instances that are appropriate for an application with the given
	 * <code>ServerPrefs</code>.
	 * @param listener to initialize instances with; may be <code>null</code>
	 * @param sorted whether to sort the list by name
	 * @param prefs <code>ServerPrefs</code> instance for which IMRs should be
	 *        selected
	 * @return a <code>List</code> of all non-deprecated
	 *         <code>AttenuationRelationship</code>s
	 */
	public static List<ScalarIMR> instanceList(
			ParameterChangeWarningListener listener, boolean sorted,
			ServerPrefs prefs) {
		return buildInstanceList(get(prefs), listener, sorted);
	}

	/**
	 * Returns a <code>List</code> of <code>AttenuationRelationship</code>
	 * instances specified by the supplied <code>Collection</code> of
	 * references.
	 * @param listener to initialize instances with; may be <code>null</code>
	 * @param sorted whether to sort the list by name
	 * @param refs to instances to retrieve
	 * @return a <code>List</code> of all non-deprecated
	 *         <code>AttenuationRelationship</code>s
	 */
	public static List<ScalarIMR> instanceList(
			ParameterChangeWarningListener listener, boolean sorted,
			Collection<AttenRelRef> refs) {
		return buildInstanceList(refs, listener, sorted);
	}

	/**
	 * Returns a <code>List</code> of <code>AttenuationRelationship</code>
	 * instances specified by the supplied references.
	 * @param listener to initialize instances with; may be <code>null</code>
	 * @param sorted whether to sort the list by name
	 * @param refs to instances to retrieve
	 * @return a <code>List</code> of all non-deprecated
	 *         <code>AttenuationRelationship</code>s
	 */
	public static List<ScalarIMR> instanceList(
			ParameterChangeWarningListener listener, boolean sorted,
			AttenRelRef... refs) {
		return buildInstanceList(Arrays.asList(refs), listener, sorted);
	}

	/**
	 * Returns a <code>List</code> of <code>AttenuationRelationship</code>
	 * instances at a specified level of development.
	 * @param listener to initialize instances with; may be <code>null</code>
	 * @param sorted whether to sort the list by name
	 * @param stati the development level(s) of the
	 *        <code>AttenuationRelationship</code> references to be retrieved
	 * @return a <code>List</code> of <code>AttenuationRelationship</code>s
	 */
	public static List<ScalarIMR> instanceList(
			ParameterChangeWarningListener listener, boolean sorted,
			DevStatus... stati) {
		return buildInstanceList(get(stati), listener, sorted);
	}

	private static List<ScalarIMR> buildInstanceList(
			Collection<AttenRelRef> arrSet,
			ParameterChangeWarningListener listener, boolean sorted) {
		List<ScalarIMR> arList = new ArrayList<>(arrSet.size());
		for (AttenRelRef arr : arrSet) {
			arList.add(arr.instance(listener));
		}
		if (sorted) Collections.sort(arList);
		return arList;
	}

	@Override
	public ScalarIMR get() {
		ScalarIMR imr = instance(null);
		imr.setParamDefaults();
		return imr;
	}
	
	public ScalarIMR instance(ParameterChangeWarningListener listener) {
		return factory.apply(listener);
	}
	
	public ErgodicIMR ergodicInstance(ParameterChangeWarningListener listener) {
		ScalarIMR instance = instance(listener);
		Preconditions.checkNotNull(instance, "Instance is null for %s", name);
		Preconditions.checkState(instance instanceof ErgodicIMR, "%s is not an ErgodicIMR instance; class: %s",
				name, instance.getClass());
		return (ErgodicIMR)instance;
	}

}
