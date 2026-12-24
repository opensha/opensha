package org.opensha.sha.earthquake.rupForecastImpl.nshm27.logicTree.gmc;

import java.util.Arrays;
import java.util.EnumMap;

import org.opensha.commons.logicTree.AffectsNone;
import org.opensha.commons.logicTree.LogicTreeNode.FixedWeightNode;
import org.opensha.nshmp.shaded.gmm.NshmpGroundMotion;
import org.opensha.nshmp.shaded.gmm.NshmpGroundMotions;
import org.opensha.nshmp.shaded.tree.NshmpBranch;
import org.opensha.nshmp.shaded.tree.NshmpLogicTree;
import org.opensha.sha.imr.ScalarIMR;
import org.opensha.sha.imr.attenRelImpl.nshmp.GroundMotionLogicTreeFilter;
import org.opensha.sha.imr.attenRelImpl.nshmp.NSHMP_GMM_Wrapper;
import org.opensha.sha.imr.logicTree.ScalarIMR_ParamsLogicTreeNode;
import org.opensha.sha.imr.logicTree.ScalarIMR_ParamsLogicTreeNode.AllTRTs;
import org.opensha.sha.imr.logicTree.ScalarIMR_ParamsLogicTreeNode.SingleTRT;
import org.opensha.sha.util.TectonicRegionType;

import com.google.common.base.Preconditions;

public class NSHM27_GMM_EpistemicModels {

	// The OpenSHA tree samples the epistemic choice. Any leaves within that choice retain their conditional weights.
	static void validateTree(NshmpLogicTree<NshmpGroundMotion> tree, String context, boolean strict) {
		Generic[] choices = Generic.values();
		if (strict)
			Preconditions.checkState(tree.size() == choices.length,
					"%s has %s leaves, expected exactly %s (one per epistemic choice)", context, tree.size(), choices.length);
		EnumMap<Generic, Double> weights = new EnumMap<>(Generic.class);
		for (NshmpBranch<NshmpGroundMotion> leaf : tree) {
			String id = leaf.id();
			Generic match = null;
			for (Generic choice : choices) {
				if (id.contains(choice.matchStr)) {
					Preconditions.checkState(match == null,
							"%s leaf '%s' matches more than one epistemic choice", context, id);
					match = choice;
				}
			}
			Preconditions.checkState(match != null, "%s has an unrecognized epistemic leaf '%s'", context, id);
			double weight = leaf.weight();
			Preconditions.checkState(Double.isFinite(weight) && weight > 0d,
					"%s leaf '%s' has invalid weight %s", context, id, weight);
			weights.merge(match, weight, Double::sum);
		}
		for (Generic choice : choices) {
			Preconditions.checkState(weights.containsKey(choice),
					"%s is missing epistemic choice '%s'", context, choice.matchStr);
			double expected = choice.getNodeWeight();
			double actual = weights.get(choice);
			Preconditions.checkState(Math.abs(actual - expected) <= 1e-8,
					"%s epistemic choice '%s' has weight %s, expected %s", context, choice.matchStr, actual, expected);
		}
	}
	
	@AffectsNone
	public enum Generic implements AllTRTs, FixedWeightNode {
		EPI_LOW("Low", "Low", NshmpGroundMotions.EPI_LO, 0.185d),
		EPI_OFF("Off", "Off", NshmpGroundMotions.EPI_OFF, 0.63d),
		EPI_HIGH("High", "High", NshmpGroundMotions.EPI_HI, 0.185d);
		
		final String name;
		final String shortName;
		final String matchStr;
		final double weight;

		private Generic(String name, String shortName, String matchStr, double weight) {
			this.name = name;
			this.shortName = shortName;
			this.matchStr = matchStr;
			this.weight = weight;
		}

		@Override
		public double getNodeWeight() {
			return weight;
		}

		@Override
		public String getFilePrefix() {
			return name();
		}

		@Override
		public String getShortName() {
			return shortName;
		}

		@Override
		public String getName() {
			return name;
		}

		@Override
		public boolean isApplicableTo(ScalarIMR imr) {
			return imr instanceof NSHMP_GMM_Wrapper;
		}

		@Override
		public void setParams(ScalarIMR imr) {
			NSHMP_GMM_Wrapper gmm = (NSHMP_GMM_Wrapper) imr;
			GroundMotionLogicTreeFilter upstream = gmm.getGroundMotionTreeFilter();
			GroundMotionLogicTreeFilter filter;
			if (upstream == null) {
				filter = new GroundMotionLogicTreeFilter.StringMatching(matchStr);
			} else {
				Preconditions.checkState(upstream instanceof GroundMotionLogicTreeFilter.StringMatching,
						"Can only combine with other string matching filters");
				String[] required = ((GroundMotionLogicTreeFilter.StringMatching) upstream).getRequired();
				required = Arrays.copyOf(required, required.length + 1);
				required[required.length - 1] = matchStr;
				filter = new GroundMotionLogicTreeFilter.StringMatching(required);
			}
			gmm.setGroundMotionTreeFilter(filter);
		}

	}
	
	@AffectsNone
	public enum Crustal implements ScalarIMR_ParamsLogicTreeNode, FixedWeightNode {
		EPI_LOW(Generic.EPI_LOW),
		EPI_OFF(Generic.EPI_OFF),
		EPI_HIGH(Generic.EPI_HIGH);

		private Generic model;

		private Crustal(Generic model) {
			this.model = model;
		}

		@Override public double getNodeWeight() { return model.getNodeWeight(); }
		@Override public String getFilePrefix() { return "CRUSTAL_"+model.getFilePrefix(); }
		@Override public String getShortName() { return model.getShortName(); }
		@Override public String getName() { return model.getName(); }

		@Override
		public boolean isApplicableTo(ScalarIMR imr, TectonicRegionType assignedTRT) {
			return (assignedTRT == TectonicRegionType.ACTIVE_SHALLOW || assignedTRT == TectonicRegionType.VOLCANIC)
					&& model.isApplicableTo(imr);
		}

		@Override
		public void setParams(ScalarIMR imr, TectonicRegionType assignedTRT) {
			if (isApplicableTo(imr, assignedTRT))
				model.setParams(imr);
		}

	}
	
	@AffectsNone
	public enum Interface implements SingleTRT, FixedWeightNode {
		EPI_LOW(Generic.EPI_LOW),
		EPI_OFF(Generic.EPI_OFF),
		EPI_HIGH(Generic.EPI_HIGH);

		private Generic model;

		private Interface(Generic model) {
			this.model = model;
		}

		@Override public double getNodeWeight() { return model.getNodeWeight(); }
		@Override public String getFilePrefix() { return "INTERFACE_"+model.getFilePrefix(); }
		@Override public String getShortName() { return model.getShortName(); }
		@Override public String getName() { return model.getName(); }

		@Override
		public TectonicRegionType getTectonicRegion() {
			return TectonicRegionType.SUBDUCTION_INTERFACE;
		}

		@Override
		public boolean isApplicableToIMR(ScalarIMR imr) {
			return model.isApplicableTo(imr);
		}

		@Override
		public void setParamsForIMR(ScalarIMR imr) {
			model.setParams(imr);
		}

	}
	
	@AffectsNone
	public enum Intraslab implements SingleTRT, FixedWeightNode {
		EPI_LOW(Generic.EPI_LOW),
		EPI_OFF(Generic.EPI_OFF),
		EPI_HIGH(Generic.EPI_HIGH);

		private Generic model;

		private Intraslab(Generic model) {
			this.model = model;
		}

		@Override public double getNodeWeight() { return model.getNodeWeight(); }
		@Override public String getFilePrefix() { return "SLAB_"+model.getFilePrefix(); }
		@Override public String getShortName() { return model.getShortName(); }
		@Override public String getName() { return model.getName(); }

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

	}

}
