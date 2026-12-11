package com.logbridge.ui.boot

/**
 * Simplified coastlines: one flat array of (longitude, latitude) pairs per closed ring.
 *
 * Same data the reference "type globe" sketch draws with, kept as plain numbers so the land mask
 * can be rasterised once at startup instead of shipping a bitmap in the APK.
 */
internal val LAND_POLYGONS: Array<FloatArray> = arrayOf(
    floatArrayOf(
        -168f, 66f, -156f, 71f, -128f, 70f, -110f, 68f, -95f, 72f, -82f, 73f, -80f, 66f, -94f, 60f, -92f, 57f, -82f, 55f, -80f, 51f, -78f, 58f, -77f, 62f, -65f, 60f, -56f, 52f, -66f, 50f,
        -60f, 46f, -70f, 43f, -76f, 35f, -81f, 31f, -80f, 25f, -83f, 29f, -90f, 30f, -97f, 27f, -97f, 21f, -91f, 19f, -87f, 21f, -88f, 16f, -83f, 15f, -83f, 9f, -77f, 9f, -81f, 7f,
        -86f, 11f, -92f, 15f, -105f, 20f, -112f, 29f, -115f, 28f, -110f, 23f, -117f, 33f, -124f, 40f, -124f, 48f, -135f, 58f, -150f, 61f, -165f, 55f, -158f, 59f, -165f, 61f,
    ),
    floatArrayOf(
        -55f, 82f, -22f, 82f, -20f, 72f, -40f, 65f, -45f, 60f, -52f, 66f, -55f, 71f, -70f, 78f,
    ),
    floatArrayOf(
        -90f, 72f, -62f, 66f, -68f, 62f, -78f, 64f, -72f, 68f,
    ),
    floatArrayOf(
        -120f, 70f, -105f, 69f, -102f, 73f, -118f, 76f,
    ),
    floatArrayOf(
        -95f, 76f, -65f, 80f, -70f, 83f, -92f, 81f,
    ),
    floatArrayOf(
        -77f, 9f, -71f, 12f, -62f, 11f, -52f, 5f, -50f, 0f, -35f, -5f, -39f, -14f, -41f, -22f, -48f, -26f, -53f, -34f, -58f, -39f, -65f, -42f, -68f, -50f, -69f, -55f, -75f, -50f, -73f, -38f,
        -71f, -18f, -76f, -14f, -81f, -5f, -79f, 1f, -78f, 7f,
    ),
    floatArrayOf(
        -85f, 22f, -80f, 23f, -74f, 20f, -78f, 20f,
    ),
    floatArrayOf(
        -74f, 20f, -68f, 19f, -72f, 18f,
    ),
    floatArrayOf(
        -17f, 15f, -17f, 21f, -10f, 30f, -6f, 36f, 10f, 37f, 11f, 33f, 20f, 31f, 32f, 31f, 37f, 22f, 43f, 12f, 51f, 12f, 40f, -3f, 40f, -15f, 35f, -24f, 28f, -33f, 18f, -35f,
        12f, -18f, 13f, -8f, 9f, -1f, 9f, 4f, -8f, 4f, -13f, 8f,
    ),
    floatArrayOf(
        44f, -25f, 43f, -17f, 49f, -12f, 50f, -16f, 47f, -25f,
    ),
    floatArrayOf(
        -9f, 37f, -9f, 43f, -1f, 44f, -5f, 48f, 2f, 51f, 8f, 54f, 8f, 57f, 11f, 56f, 19f, 54f, 24f, 60f, 22f, 65f, 17f, 61f, 18f, 59f, 12f, 56f, 5f, 59f, 5f, 62f,
        15f, 69f, 28f, 71f, 40f, 67f, 44f, 68f, 68f, 69f, 75f, 73f, 105f, 78f, 130f, 73f, 160f, 70f, 180f, 68f, 179f, 65f, 163f, 60f, 162f, 55f, 156f, 51f, 155f, 59f, 142f, 59f,
        135f, 54f, 141f, 52f, 135f, 44f, 129f, 42f, 129f, 35f, 126f, 35f, 121f, 40f, 122f, 31f, 110f, 20f, 106f, 20f, 109f, 12f, 105f, 9f, 100f, 13f, 104f, 1f, 98f, 8f, 97f, 17f,
        90f, 22f, 80f, 15f, 77f, 8f, 72f, 20f, 67f, 25f, 57f, 25f, 48f, 30f, 56f, 26f, 60f, 22f, 52f, 17f, 43f, 13f, 35f, 28f, 35f, 36f, 27f, 37f, 26f, 40f, 23f, 36f,
        19f, 42f, 14f, 45f, 18f, 40f, 16f, 38f, 10f, 44f, 3f, 43f, 0f, 39f, -5f, 36f,
    ),
    floatArrayOf(
        -5f, 50f, 1f, 51f, 0f, 53f, -3f, 58f, -6f, 58f, -4f, 53f,
    ),
    floatArrayOf(
        -10f, 52f, -6f, 52f, -6f, 55f, -10f, 54f,
    ),
    floatArrayOf(
        -24f, 65f, -14f, 66f, -18f, 63f,
    ),
    floatArrayOf(
        130f, 31f, 141f, 36f, 142f, 45f, 139f, 38f, 131f, 34f,
    ),
    floatArrayOf(
        95f, 5f, 106f, -6f, 101f, -3f,
    ),
    floatArrayOf(
        109f, 1f, 117f, 7f, 117f, -4f, 110f, -3f,
    ),
    floatArrayOf(
        105f, -6f, 115f, -8f, 106f, -8f,
    ),
    floatArrayOf(
        131f, -1f, 150f, -6f, 148f, -10f, 138f, -8f,
    ),
    floatArrayOf(
        114f, -22f, 122f, -17f, 131f, -12f, 137f, -12f, 136f, -16f, 142f, -11f, 146f, -19f, 153f, -28f, 150f, -37f, 141f, -38f, 136f, -35f, 130f, -32f, 115f, -34f,
    ),
    floatArrayOf(
        172f, -34f, 178f, -38f, 174f, -41f, 167f, -46f, 173f, -41f,
    ),
    floatArrayOf(
        -180f, -72f, -60f, -72f, -58f, -64f, -50f, -76f, 0f, -70f, 90f, -66f, 180f, -72f, 180f, -90f, -180f, -90f,
    ),
)
