package org.opensha.sha.imr.logicTree;

import org.opensha.commons.logicTree.LogicTreeNode;
import org.opensha.sha.imr.ScalarIMR;
import org.opensha.sha.imr.param.OtherParams.TectonicRegionTypeParam;
import org.opensha.sha.util.TectonicRegionType;

/**
 * {@link LogicTreeNode} implementation that sets parameters on a {@link ScalarIMR} for hazard calculation.
 * 
 * @author kevin
 *
 */
public interface ScalarIMR_ParamsLogicTreeNode extends LogicTreeNode {

	/**
	 * @param imr the IMR to configure
	 * @param assignedTRT the TRT under which the IMR is registered in the hazard calculation
	 * @return whether this node applies to the IMR in the assigned TRT
	 */
	public boolean isApplicableTo(ScalarIMR imr, TectonicRegionType assignedTRT);
	
	/**
	 * Sets parameters in the supplied {@link ScalarIMR} for this logic tree node
	 *
	 * @param imr the IMR to configure
	 * @param assignedTRT the TRT under which the IMR is registered in the hazard calculation
	 */
	public void setParams(ScalarIMR imr, TectonicRegionType assignedTRT);

	/**
	 * Checks applicability using the IMR's own TRT when no TRT has been assigned.
	 */
	public default boolean isApplicableTo(ScalarIMR imr) {
		return isApplicableTo(imr, getModelTRT(imr));
	}

	/**
	 * Applies this node using the IMR's own TRT when no TRT has been assigned.
	 */
	public default void setParams(ScalarIMR imr) {
		setParams(imr, getModelTRT(imr));
	}

	private static TectonicRegionType getModelTRT(ScalarIMR imr) {
		if (imr == null || !imr.getOtherParams().containsParameter(TectonicRegionTypeParam.NAME))
			return null;
		return imr.getOtherParams().getParameter(TectonicRegionType.class, TectonicRegionTypeParam.NAME).getValue();
	}

	/**
	 * Applies the same parameter changes to compatible IMRs regardless of their assigned TRT.
	 */
	public interface AllTRTs extends ScalarIMR_ParamsLogicTreeNode {

		@Override
		public boolean isApplicableTo(ScalarIMR imr);

		@Override
		public void setParams(ScalarIMR imr);

		@Override
		public default boolean isApplicableTo(ScalarIMR imr, TectonicRegionType assignedTRT) {
			return isApplicableTo(imr);
		}

		@Override
		public default void setParams(ScalarIMR imr, TectonicRegionType assignedTRT) {
			setParams(imr);
		}
	}

	/**
	 * Applies parameter changes to compatible IMRs assigned to one TRT.
	 */
	public interface SingleTRT extends ScalarIMR_ParamsLogicTreeNode {

		public TectonicRegionType getTectonicRegion();

		public boolean isApplicableToIMR(ScalarIMR imr);

		public void setParamsForIMR(ScalarIMR imr);

		@Override
		public default boolean isApplicableTo(ScalarIMR imr, TectonicRegionType assignedTRT) {
			return assignedTRT == getTectonicRegion() && isApplicableToIMR(imr);
		}

		@Override
		public default void setParams(ScalarIMR imr, TectonicRegionType assignedTRT) {
			if (isApplicableTo(imr, assignedTRT))
				setParamsForIMR(imr);
		}
	}
}
