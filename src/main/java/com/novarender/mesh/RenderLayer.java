package com.novarender.mesh;

/**
 * Draw layer a face belongs to. Mirrors the three vanilla bandings a custom
 * renderer needs; the GL pipeline binds a different program/blend state per
 * layer (solid: opaque, cutout: alpha-test, translucent: transparent+sorted
 * far-to-near by the caller).
 */
public enum RenderLayer {
    SOLID,
    CUTOUT,
    TRANSLUCENT
}
