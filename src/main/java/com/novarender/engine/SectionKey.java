package com.novarender.engine;

/** Identity of one chunk section (16x16x16 block volume). */
public record SectionKey(int chunkX, int sectionY, int chunkZ) {
    public static SectionKey of(int chunkX, int sectionY, int chunkZ) {
        return new SectionKey(chunkX, sectionY, chunkZ);
    }
}
