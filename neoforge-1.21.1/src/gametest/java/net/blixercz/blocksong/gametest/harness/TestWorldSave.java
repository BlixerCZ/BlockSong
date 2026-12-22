package net.blixercz.blocksong.gametest.harness;

public record TestWorldSave(ClientGameTestContext context, String name) {
    public TestSingleplayerContext open() {
        context.runOnClient(m -> m.createWorldOpenFlows().openWorld(name, () -> {
            throw new AssertionError("Could not open the world");
        }));
        return new TestSingleplayerContext(context, this);
    }
}
