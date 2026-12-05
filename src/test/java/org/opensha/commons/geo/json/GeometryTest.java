package org.opensha.commons.geo.json;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.opensha.commons.geo.Location;

import com.google.gson.Gson;

public class GeometryTest {

	private static final Gson GSON = new Gson();

	private static String geometry(String type, String coordinates) {
		return "{\"type\":\"" + type + "\",\"coordinates\":" + coordinates + "}";
	}

	@Test
	public void checksDepthsAcrossGeometryTypes() {
		String point = "[0,0%s]";
		String line = "[[0,0,0],[1,1%s]]";
		String multiLine = "[[[2,2,0],[3,3,0]]," + line + "]";
		String ring = "[[0,0,0],[4,0,0],[4,4,0],[0,4,0],[0,0,0]]";
		String hole = "[[1,1,0],[1,2,0],[2,1%s],[1,1,0]]";
		String polygon = "[" + ring + "," + hole + "]";
		String multiPolygon = "[[" + ring + "]," + polygon + "]";
		String collection = "{\"type\":\"GeometryCollection\",\"geometries\":["
				+ geometry("Point", "[5,5,0]") + "," + geometry("MultiPolygon", multiPolygon) + "]}";

		String[] examples = {
				geometry("Point", point),
				geometry("MultiPoint", line),
				geometry("LineString", line),
				geometry("MultiLineString", multiLine),
				geometry("Polygon", polygon),
				geometry("MultiPolygon", multiPolygon),
				collection
		};
		for (String example : examples) {
			Geometry complete = GSON.fromJson(example.formatted(",0"), Geometry.class);
			assertTrue(complete.type.toString(), complete.hasDepthsForAllCoordinates());
			complete.setSerializeZeroDepths(false);
			assertTrue(complete.type.toString(), complete.hasDepthsForAllCoordinates());

			Geometry incomplete = GSON.fromJson(example.formatted(""), Geometry.class);
			assertFalse(incomplete.type.toString(), incomplete.hasDepthsForAllCoordinates());
			incomplete.setSerializeZeroDepths(true);
			assertFalse(incomplete.type.toString(), incomplete.hasDepthsForAllCoordinates());
		}
	}

	@Test
	public void countsJavaLocationsAndEmptyGeometriesAsComplete() {
		Geometry point = new Geometry.Point(new Location(0d, 0d));
		assertFalse(point.isSerializeZeroDepths());
		assertTrue(point.hasDepthsForAllCoordinates());

		Geometry emptyPoint = GSON.fromJson("{\"type\":\"Point\"}", Geometry.class);
		Geometry emptyCollection = new Geometry.GeometryCollection();
		assertTrue(emptyPoint.hasDepthsForAllCoordinates());
		assertTrue(emptyCollection.hasDepthsForAllCoordinates());
	}
}
