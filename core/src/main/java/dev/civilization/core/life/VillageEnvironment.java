package dev.civilization.core.life;

/**
 * 村庄环境的只读快照。生命周期引擎不直接碰 Minecraft 世界，只吃这个快照——
 * 这样人口学与寿命逻辑可以在单测里跑，也可以在未来接不同的世界实现。
 */
public record VillageEnvironment(
        boolean warTorn,
        boolean prosperous,
        double foodRatio,
        double populationRatio,
        boolean recentDeaths) {

    /** 和平、温饱、不拥挤的默认环境。 */
    public static VillageEnvironment idle() {
        return new VillageEnvironment(false, false, 1.0, 0.4, false);
    }

    public static VillageEnvironment atWar() {
        return new VillageEnvironment(true, false, 0.6, 0.4, true);
    }
}
