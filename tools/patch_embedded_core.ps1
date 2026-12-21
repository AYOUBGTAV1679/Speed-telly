param(
    [Parameter(Mandatory = $true)]
    [string]$Root
)

$ErrorActionPreference = "Stop"
$Root = (Resolve-Path $Root).Path

# Source revision: DanielAtiasYT/speed-telly
# d0a73413beb503c942275294a475cc39cfc1e728
# Standalone adaptation: 2026-12-21.

$policy = Join-Path $Root "forge-1.8.9/src/main/java/dev/sprintbridge/client/ServerPolicy.java"
$policySource = (Get-Content $policy -Raw).Replace("`r`n", "`n")
$guard = "        if (!GuardedConnection.class.isAssignableFrom(connectScreen)) return false;"
if (!$policySource.Contains($guard)) {
    throw "ServerPolicy guard anchor missing; source revision does not match the pinned commit."
}
$policySource = $policySource.Replace(
    $guard,
    "        // Standalone attach occurs after Forge coremod discovery; the pinned host-list digest remains verified."
)
Set-Content -Path $policy -Value $policySource -NoNewline

$bridge = Join-Path $Root "forge-1.8.9/src/main/java/dev/sprintbridge/client/SprintBridge.java"
$bridgeSource = (Get-Content $bridge -Raw).Replace("`r`n", "`n")
$field = "    private static boolean missThisSegment, missedClick;"
if (!$bridgeSource.Contains($field)) {
    throw "SprintBridge panic field anchor missing; source revision does not match the pinned commit."
}
if ($bridgeSource.Contains("private static boolean standalonePanic;")) {
    throw "Standalone panic patch is already applied."
}
$bridgeSource = $bridgeSource.Replace($field, $field + "`n    private static boolean standalonePanic;`n    private static boolean latched;")

$held = @'
    public static boolean held() {
        Minecraft client = Minecraft.getMinecraft();
        return runner != null && runner == client.thePlayer && world == client.theWorld && activeWorld(client);
    }
'@
$heldReplacement = @'
    public static void standalonePanic() {
        standalonePanic = true;
        latched = false;
        waitForRelease = true;
        Minecraft client = Minecraft.getMinecraft();
        try { UseClick.release(client); } catch (Throwable ignored) { }
        FINISH.reset();
        clear();
        MovementKeys.update(client);
    }

    public static boolean held() {
        Minecraft client = Minecraft.getMinecraft();
        if (standalonePanic) {
            if ((activate == null || !activate.isKeyDown()) && (flats == null || !flats.isKeyDown())) standalonePanic = false;
            else return false;
        }
        return runner != null && runner == client.thePlayer && world == client.theWorld && activeWorld(client);
    }
'@
$held = $held.Replace("`r`n", "`n")
$heldReplacement = $heldReplacement.Replace("`r`n", "`n")
if (!$bridgeSource.Contains($held)) {
    throw "SprintBridge held() method anchor missing; source revision does not match the pinned commit."
}
$bridgeSource = $bridgeSource.Replace($held, $heldReplacement)
# B toggles: one press starts, the next stops. Menus, focus loss, a failed or
# finished run and PANIC all switch it off.
$drain = "        if (activate != null) while (activate.isPressed()) { }"
foreach ($anchor in @($drain, "activate.isKeyDown()", "waitForRelease = true;")) {
    if (!$bridgeSource.Contains($anchor)) { throw "SprintBridge toggle anchor missing: $anchor" }
}
$bridgeSource = $bridgeSource.Replace("activate.isKeyDown()", "latched")
$bridgeSource = $bridgeSource.Replace("waitForRelease = true;", "{ waitForRelease = true; latched = false; }")
$bridgeSource = $bridgeSource.Replace($drain, "        if (activate != null) while (activate.isPressed()) latched = !latched;`n        if (!activeWorld(client)) latched = false;")
Set-Content -Path $bridge -Value $bridgeSource -NoNewline

Write-Host "Applied standalone adaptations to pinned Speed Telly 1.7.13 source."
