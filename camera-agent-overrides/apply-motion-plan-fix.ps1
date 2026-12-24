param([Parameter(Mandatory=$true)][string]$SourceRoot)
$ErrorActionPreference = 'Stop'
$path = Join-Path $SourceRoot 'speed_telly_bridge.py'
$py = [IO.File]::ReadAllText($path)
$nl = [Environment]::NewLine

$marker = '    def pick(self, first):'
$method = @'
    def _travel_keys_to_world_yaw(self, desired_yaw, current_camera_yaw):
        delta = (float(desired_yaw) - float(current_camera_yaw) + 180.0) % 360.0 - 180.0
        sector = int(round(delta / 45.0))
        self.press("forward", abs(sector) <= 1)
        self.press("back", abs(sector) >= 3)
        self.press("left", -3 <= sector <= -1)
        self.press("right", 1 <= sector <= 3)

    def travel_keys_with_plan(self, yaw_deg, sample):
        """Apply the Java planner's coast window and predicted post-entry diagonal."""
        plan = getattr(self.camera, "last_motion_plan", None)
        if not plan or len(plan) != 9:
            self.travel_keys(yaw_deg)
            return
        try:
            early_coast, coast_delay, late_coast, brake_ticks, _cap_last, landing_ticks, strafe_sign, plan_sample, entry_wait = (
                int(value) for value in plan
            )
            sample = int(sample)
        except (TypeError, ValueError):
            self.travel_keys(yaw_deg)
            return
        tick = max(1, (max(0, sample - plan_sample) // 400) + 1)
        if landing_ticks <= 0 or tick > landing_ticks:
            self.travel_keys(yaw_deg)
            return
        early_window = tick > coast_delay and tick <= coast_delay + early_coast
        late_window = late_coast > 0 and tick > landing_ticks - late_coast
        if early_window or late_window:
            for key in ("forward", "back", "left", "right"):
                self.press(key, False)
            return
        entry_window = max(0, entry_wait) + 3
        if tick <= entry_window:
            self.travel_keys(yaw_deg)
            return
        movement_yaw = getattr(self, "segment_target_yaw", self.camera_base_yaw)
        diagonal_yaw = movement_yaw + 180.0 - max(-1, min(1, strafe_sign)) * 45.0
        current_camera_yaw = self.camera_base_yaw + float(yaw_deg)
        self._travel_keys_to_world_yaw(diagonal_yaw, current_camera_yaw)

'@
if (!$py.Contains('def travel_keys_with_plan(self, yaw_deg, sample):')) {
    if (!$py.Contains($marker)) { throw 'Engine.pick insertion point is missing.' }
    $py = $py.Replace($marker, $method + $marker)
}
$turn = '        turn = cfg["turn_deg"] * rng.uniform(.97, 1.0) * sign'
if (!$py.Contains('self.segment_target_yaw = self.camera_base_yaw + turn')) {
    if (!$py.Contains($turn)) { throw 'Segment yaw initialization is missing.' }
    $py = $py.Replace($turn, $turn + $nl + '        self.segment_target_yaw = self.camera_base_yaw + turn')
}
$old = @'
            if self.armed and self.b.game_foreground() and self.phys("key_main"):
                self.session()
                while self.phys("key_main") and not self.quit: time.sleep(0.02)
'@
$new = @'
            if self.armed and self.b.game_foreground() and self.phys("key_main"):
                try:
                    self.session()
                except Exception as error:
                    self.release_all()
                    self.armed = False
                    self.log("Sequence stopped safely: %s: %s" % (type(error).__name__, error))
                while self.phys("key_main") and not self.quit: time.sleep(0.02)
'@
if (!$py.Contains('Sequence stopped safely:')) {
    if (!$py.Contains($old)) { throw 'Engine.run session block is missing.' }
    $py = $py.Replace($old,$new)
}
if (!$py.Contains('def travel_keys_with_plan(self, yaw_deg, sample):') -or !$py.Contains('self.segment_target_yaw = self.camera_base_yaw + turn') -or !$py.Contains('Sequence stopped safely:')) {
    throw 'Motion-plan patch validation failed.'
}
[IO.File]::WriteAllText($path,$py,[Text.UTF8Encoding]::new($false))
Write-Host 'Added missing travel_keys_with_plan() and safe engine exception handling.'
