package net.blixercz.blocksong.gametest.harness;

/** The classes in this package stand in for the part of Fabric's client gametest API that the shared test uses. */
public interface FabricClientGameTest {
    void runTest(ClientGameTestContext context);
}
