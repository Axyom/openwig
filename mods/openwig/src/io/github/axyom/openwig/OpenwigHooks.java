package io.github.axyom.openwig;

import bml.api.At;
import bml.api.Bml;
import bml.api.Hook;
import com.bitwig.flt.app.BitwigStudioMain; // Bitwig's application entry point

/** OpenWig's only hook: start the bridge and the MCP server (with the mod_* tools) when Bitwig starts. */
public final class OpenwigHooks {
    private static final Bml.Mod MOD = Bml.mod("openwig");

    private OpenwigHooks() {}

    @Hook(id = "bitwigstudiomain-main-entry", target = BitwigStudioMain.class,
          method = "main([Ljava/lang/String;)V", at = At.ENTRY)
    public static void startBridge() {
        try {
            // Before the servers: until the token is loaded both refuse every client.
            MOD.log("access token in " + OpenwigAuth.init(MOD.resource("auth")) + " (clients send it; see README)");
        } catch (Throwable t) {
            MOD.log("cannot load or create the access token: both servers will refuse all clients", t);
        }
        try {
            Bootstrap.start();
            MOD.log("bridge starting on 127.0.0.1:" + Bootstrap.port());
        } catch (Throwable t) {
            MOD.log("bridge failed to start", t);
        }
        try {
            ModTools.register(new ModBuilder(MOD.resource("workspace"), MOD.resource("ecj")));
            MOD.log("mod tools " + (ModTools.enabled() ? "on" : "off (Settings, Mods, OpenWig Bridge)"));
        } catch (Throwable t) {
            MOD.log("mod tools unavailable", t);
        }
        try {
            McpServer.start();
            MOD.log("mcp listening on http://127.0.0.1:" + McpServer.port() + McpServer.PATH);
        } catch (Throwable t) {
            MOD.log("mcp server failed to start", t);
        }
    }
}
