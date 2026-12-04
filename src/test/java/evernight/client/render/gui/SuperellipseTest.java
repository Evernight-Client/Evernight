package evernight.client.render.gui;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SuperellipseTest {
    private static final float EPSILON = 1.0E-5F;

    @Test
    @DisplayName("切点处取 1、边角处取 0")
    void profileHitsTangents() {
        assertEquals(1.0F, Superellipse.cornerProfile(0.0F, 4.0F), EPSILON);
        assertEquals(0.0F, Superellipse.cornerProfile(1.0F, 4.0F), EPSILON);
    }

    @Test
    @DisplayName("指数 2 等同于普通圆弧")
    void exponentTwoMatchesCircularArc() {
        for (float distance = 0.0F; distance <= 1.0F; distance += 0.05F) {
            float expected = (float) Math.sqrt(Math.max(0.0F, 1.0F - distance * distance));
            assertEquals(expected, Superellipse.cornerProfile(distance, 2.0F), EPSILON,
                    "distance=" + distance);
        }
    }

    @Test
    @DisplayName("指数越大越贴合直边，切点处曲率趋近 0")
    void higherExponentHugsTheStraightEdge() {
        for (float distance = 0.1F; distance < 1.0F; distance += 0.1F) {
            assertTrue(Superellipse.cornerProfile(distance, 4.0F)
                            > Superellipse.cornerProfile(distance, 2.0F),
                    "distance=" + distance);
            assertTrue(Superellipse.cornerProfile(distance, 8.0F)
                            > Superellipse.cornerProfile(distance, 4.0F),
                    "distance=" + distance);
        }
        // Near the tangent point a plain circle already drops, while the squircle stays almost flat.
        float circleDrop = 1.0F - Superellipse.cornerProfile(0.01F, 2.0F);
        float squircleDrop = 1.0F - Superellipse.cornerProfile(0.01F, 4.0F);
        assertTrue(squircleDrop < circleDrop * 0.01F);
    }

    @Test
    @DisplayName("指数低于 2 时按 2 处理")
    void exponentIsClamped() {
        assertEquals(Superellipse.cornerProfile(0.5F, 2.0F),
                Superellipse.cornerProfile(0.5F, 1.0F), EPSILON);
    }
}
