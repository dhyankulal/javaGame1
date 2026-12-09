import javax.sound.sampled.*;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.util.*;
import java.util.List;

public class ApexHorizon3D extends JPanel implements ActionListener, KeyListener {

    // Window & 3D Projection Constants
    private static final int WIDTH = 1120;
    private static final int HEIGHT = 720;
    private static final double NEAR_PLANE = 1.5;
    private static final double FAR_PLANE = 440.0;

    // Road Geometry Constants
    private static final double ROAD_HALF_WIDTH = 14.5;
    private static final double SHOULDER_WIDTH = 17.8;
    private static final double SEGMENT_LEN = 12.0;

    // Game States
    private enum State { MENU, COUNTDOWN, PLAYING, PAUSED, GAME_OVER }
    private State state = State.MENU;
    private final javax.swing.Timer timer;
    private final Random rng = new Random();
    private final boolean[] keys = new boolean[512];

    // Difficulty Tiers (Easy is challenging; Medium & Hard escalate speed, oncoming traffic & hazards)
    private enum Difficulty {
        EASY("EASY", "HIGH-SPEED TRAFFIC • ROADBLOCKS • POLICE", 28.0, 16.0, 0.85, 0.00, 0.25, 38.0, new Color(65, 225, 135)),
        MEDIUM("MEDIUM", "ONCOMING FAST LANE • SHARPER CORNERS", 23.0, 13.0, 1.15, 0.25, 0.42, 30.0, new Color(255, 190, 45)),
        HARD("HARD", "EXTREME TRAFFIC • ONCOMING • RUTHLESS COPS", 19.0, 11.0, 1.42, 0.42, 0.60, 24.0, new Color(255, 55, 85));

        final String label, desc;
        final double startTime, checkpointBonus, curveMult, oncomingChance, barrierChance, spawnGap;
        final Color color;

        Difficulty(String label, String desc, double startTime, double checkpointBonus,
                   double curveMult, double oncomingChance, double barrierChance, double spawnGap, Color color) {
            this.label = label;
            this.desc = desc;
            this.startTime = startTime;
            this.checkpointBonus = checkpointBonus;
            this.curveMult = curveMult;
            this.oncomingChance = oncomingChance;
            this.barrierChance = barrierChance;
            this.spawnGap = spawnGap;
            this.color = color;
        }
    }

    private Difficulty selectedDifficulty = Difficulty.EASY;

    // Vehicle Garage Specs
    private static class CarSpec {
        final String name, tag;
        final double maxSpeed, accel, steerSpeed, maxArmor;
        final Color primary, accent;

        CarSpec(String name, String tag, double maxSpeed, double accel, double steerSpeed, double maxArmor, Color primary, Color accent) {
            this.name = name;
            this.tag = tag;
            this.maxSpeed = maxSpeed;
            this.accel = accel;
            this.steerSpeed = steerSpeed;
            this.maxArmor = maxArmor;
            this.primary = primary;
            this.accent = accent;
        }
    }

    private final CarSpec[] garage = {
        new CarSpec("APEX GT-R", "PRECISION SUPERCAR", 164, 56, 21.5, 100, new Color(230, 35, 60), new Color(255, 215, 80)),
        new CarSpec("VIPER DRIFT", "AGILE CORNER MASTER", 156, 60, 25.0, 85, new Color(0, 185, 245), new Color(255, 65, 155)),
        new CarSpec("TITAN V8", "HEAVY ARMORED RAMMER", 150, 52, 19.0, 145, new Color(245, 145, 20), new Color(240, 245, 255))
    };
    private int selectedCarIndex = 0;
    private int pauseSelection = 0;

    // Road-Locked Player Physics (Zero unwanted drifting on straight roads!)
    private double roadOffset = 3.2;     // Lateral offset from road centerline (-13.0 to +13.0)
    private double lateralSpeed = 0;     // Tightly damped lateral velocity
    private double playerZ = 0;
    private double speed = 0;
    private double carVisualYaw = 0;
    private double carRoll = 0;
    private double carPitch = 0;
    private double animTime = 0;
    private double countdownTimer = 3.2;
    private double recoveryShield = 0;
    private int lastBeep = 4;
    private boolean drifting = false;
    private boolean boosting = false;
    private boolean hoodCamera = false;

    // Gameplay State
    private double armor = 100;
    private double nitro = 100;
    private double checkpointTime = 28.0;
    private double lastCheckpointZ = 0;
    private double nextCheckpointZ = 1350.0;
    private int score = 0;
    private int highScore = 0;
    private int combo = 1;
    private double comboTimer = 0;
    private int heatLevel = 1;
    private double shakeIntensity = 0;
    private double flashAlpha = 0;
    private Color flashColor = Color.WHITE;
    private String bannerText = "";
    private Color bannerColor = Color.CYAN;
    private double bannerTimer = 0;
    private String gameOverReason = "";

    // World Entities
    private final List<TrafficVehicle> traffic = new ArrayList<>();
    private final List<RoadBarrier> barriers = new ArrayList<>();
    private final List<BoostGate> gates = new ArrayList<>();
    private final List<SparkParticle> sparks = new ArrayList<>();
    private double nextTrafficZ = 180;
    private double nextBarrierZ = 280;
    private double nextGateZ = 320;

    private SoundEngine soundEngine;

    public ApexHorizon3D() {
        setPreferredSize(new Dimension(WIDTH, HEIGHT));
        setBackground(new Color(18, 22, 38));
        setFocusable(true);
        addKeyListener(this);

        soundEngine = new SoundEngine();
        soundEngine.start();

        timer = new javax.swing.Timer(16, this);
        timer.start();
    }

    private void startNewRun() {
        CarSpec spec = garage[selectedCarIndex];
        playerZ = 0;
        roadOffset = 3.2; // Cleanly centered in right-inner lane
        lateralSpeed = 0;
        speed = 0;
        carVisualYaw = 0;
        carRoll = 0;
        carPitch = 0;
        armor = spec.maxArmor;
        nitro = 100;
        checkpointTime = selectedDifficulty.startTime;
        lastCheckpointZ = 0;
        nextCheckpointZ = 1350.0;
        score = 0;
        combo = 1;
        comboTimer = 0;
        heatLevel = 1;
        shakeIntensity = 0;
        flashAlpha = 0;
        bannerTimer = 0;
        recoveryShield = 0;

        traffic.clear();
        barriers.clear();
        gates.clear();
        sparks.clear();

        nextTrafficZ = 180;
        nextBarrierZ = 280;
        nextGateZ = 320;

        for (int i = 0; i < 16; i++) {
            spawnTrafficAhead();
        }

        countdownTimer = 3.2;
        lastBeep = 4;
        state = State.COUNTDOWN;
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        double dt = 0.016;
        animTime += dt;

        if (state == State.COUNTDOWN) {
            updateCountdown(dt);
        } else if (state == State.PLAYING) {
            updatePlaying(dt);
        } else if (state == State.PAUSED) {
            soundEngine.update(0, false, false);
        } else {
            playerZ += 45 * dt;
            roadOffset = Math.sin(animTime * 0.6) * 2.5;
            soundEngine.update(0, false, false);
        }
        repaint();
    }

    private void updateCountdown(double dt) {
        countdownTimer -= dt;
        int ceilSec = (int) Math.ceil(countdownTimer);
        if (ceilSec < lastBeep && ceilSec >= 1) {
            lastBeep = ceilSec;
            soundEngine.triggerTone(520.0, 2200);
        }

        boolean revving = keys[KeyEvent.VK_W] || keys[KeyEvent.VK_UP];
        double rev = revving ? (0.45 + Math.sin(animTime * 30.0) * 0.1) : 0.08;
        carPitch = revving ? -0.018 : 0.0;
        soundEngine.update(rev, false, false);

        if (countdownTimer <= 0) {
            state = State.PLAYING;
            speed = revving ? 68.0 : 45.0;
            soundEngine.triggerTone(880.0, 4000);
            triggerBanner(revving ? "TURBO LAUNCH! GO!" : "GO! REACH CHECKPOINT 1!", new Color(75, 255, 145));
        }
    }

    private void updatePlaying(double dt) {
        CarSpec spec = garage[selectedCarIndex];

        boolean up = keys[KeyEvent.VK_W] || keys[KeyEvent.VK_UP];
        boolean down = keys[KeyEvent.VK_S] || keys[KeyEvent.VK_DOWN];
        boolean left = keys[KeyEvent.VK_A] || keys[KeyEvent.VK_LEFT];
        boolean right = keys[KeyEvent.VK_D] || keys[KeyEvent.VK_RIGHT];
        boolean handbrake = keys[KeyEvent.VK_SPACE];
        boolean nitroKey = keys[KeyEvent.VK_SHIFT];

        if (recoveryShield > 0) {
            recoveryShield = Math.max(0, recoveryShield - dt);
        }

        // Timer & Heat Escalation
        checkpointTime -= dt;
        if (checkpointTime <= 0) {
            checkpointTime = 0;
            triggerGameOver("TIME EXPIRED!");
            return;
        }
        heatLevel = 1 + (int) (playerZ / 1350.0);

        // Nitro Boost
        boosting = nitroKey && nitro > 2.0 && speed > 30;
        if (boosting) {
            nitro = Math.max(0, nitro - 26.0 * dt);
            if (rng.nextInt(2) == 0) spawnExhaustFlame();
        } else {
            nitro = Math.min(100, nitro + 4.5 * dt);
        }

        // Acceleration & Braking
        double targetMax = spec.maxSpeed * (boosting ? 1.32 : 1.0);
        if (up) {
            double recoveryBoost = (speed < 70.0) ? 1.35 : 1.0;
            speed += spec.accel * recoveryBoost * (boosting ? 1.85 : 1.0) * dt;
            carPitch += (-0.032 - carPitch) * 0.14;
        } else if (down) {
            speed -= 95.0 * dt;
            carPitch += (0.048 - carPitch) * 0.16;
        } else {
            speed -= 14.0 * dt;
            carPitch *= 0.88;
        }
        speed = Math.max(0, Math.min(targetMax, speed));
        playerZ += speed * dt;

        // =====================================================================
        // PRECISION ARCADE STEERING (Zero Drift When Driving Straight!)
        // =====================================================================
        double steerInput = (right ? 1.0 : 0.0) - (left ? 1.0 : 0.0);
        drifting = handbrake && Math.abs(steerInput) > 0.1 && speed > 65;

        double steerMult = drifting ? 1.38 : 1.0;
        double targetLatSpeed = steerInput * spec.steerSpeed * steerMult;

        if (Math.abs(steerInput) > 0.05) {
            // Crisp response when steering
            double response = drifting ? 0.16 : 0.34;
            lateralSpeed += (targetLatSpeed - lateralSpeed) * response;
        } else {
            // Immediate straight-line snap when steering keys are released!
            lateralSpeed *= drifting ? 0.82 : 0.52;
            if (Math.abs(lateralSpeed) < 0.15) lateralSpeed = 0;
        }

        roadOffset += lateralSpeed * dt;

        if (drifting) {
            speed -= 8.0 * dt;
            nitro = Math.min(100, nitro + 10.0 * dt);
            score += (int) (speed * 0.16 * combo);
            spawnDriftSparks();
        }

        // Visual Car Yaw & Roll (Aligned cleanly with road tangent so car never looks sideways on straights)
        double roadSlope = getRoadSlope(playerZ);
        double targetVisualYaw = roadSlope + (lateralSpeed / 48.0) + (drifting ? steerInput * 0.22 : 0);
        carVisualYaw += (targetVisualYaw - carVisualYaw) * 0.22;
        carRoll += (-steerInput * 0.085 - carRoll) * 0.18;

        // Guardrail Boundary Check (Smoothly keeps car on the asphalt)
        double maxOffset = ROAD_HALF_WIDTH - 1.35;
        if (Math.abs(roadOffset) > maxOffset) {
            double sign = Math.signum(roadOffset);
            roadOffset = sign * maxOffset;
            lateralSpeed = 0;
            speed *= 0.94;
            if (recoveryShield <= 0) {
                armor -= (selectedDifficulty == Difficulty.HARD ? 7.0 : 3.5) * dt * 10;
            }
            shakeIntensity = 4.5;
            spawnWallSparks(getRoadCenterX(playerZ) + roadOffset + sign * 1.1, playerZ);
            soundEngine.triggerScrape();
            if (armor <= 0) {
                armor = 0;
                triggerGameOver("GUARDRAIL IMPACT DESTROYED CAR!");
                return;
            }
        }

        // Checkpoint Reached
        if (playerZ >= nextCheckpointZ) {
            double bonus = Math.max(9.5, selectedDifficulty.checkpointBonus - heatLevel * 0.8);
            checkpointTime = Math.min(42.0, checkpointTime + bonus);
            lastCheckpointZ = nextCheckpointZ;
            nextCheckpointZ += 1450.0 + heatLevel * 150.0;
            int bonusPts = (int) (1200 * combo * selectedDifficulty.curveMult);
            score += bonusPts;
            flashColor = new Color(60, 255, 140);
            flashAlpha = 0.22;
            triggerBanner("CHECKPOINT! +" + (int) bonus + "s TIME  (+" + bonusPts + ")", new Color(70, 255, 150));
            soundEngine.triggerTone(880.0, 3500);
        }

        // Score & Combo Decay
        score += (int) (speed * dt * 14 * combo * selectedDifficulty.curveMult);
        if (combo > 1) {
            comboTimer -= dt;
            if (comboTimer <= 0) combo = 1;
        }

        // Spawn Traffic, Barriers & Boost Gates Ahead
        while (nextTrafficZ < playerZ + FAR_PLANE) spawnTrafficAhead();
        while (nextBarrierZ < playerZ + FAR_PLANE) spawnBarrierAhead();
        while (nextGateZ < playerZ + FAR_PLANE) spawnGateAhead();

        double playerWorldX = getRoadCenterX(playerZ) + roadOffset;

        // Update Traffic & Collisions
        Iterator<TrafficVehicle> it = traffic.iterator();
        while (it.hasNext()) {
            TrafficVehicle v = it.next();
            v.update(dt, roadOffset, playerZ, heatLevel, selectedDifficulty);

            if (v.z < playerZ - 35) {
                it.remove();
                continue;
            }

            double dz = Math.abs(v.z - playerZ);
            double dx = Math.abs(v.laneOffset - roadOffset);
            double hitW = (v.width + 2.15) * 0.5;
            double hitL = (v.length + 4.3) * 0.5;

            if (dz < hitL && dx < hitW) {
                if (selectedCarIndex == 2 && boosting) {
                    it.remove();
                    score += 600 * combo;
                    shakeIntensity = 11;
                    spawnCrashSparks(v.getWorldX(), v.z);
                    soundEngine.triggerCrash();
                    triggerBanner("TITAN SMASH! +600", Color.ORANGE);
                } else if (recoveryShield <= 0) {
                    it.remove(); // Clear collided car cleanly
                    double impactMult = v.oncoming ? 1.45 : 1.0;
                    speed = Math.max(52.0, speed * 0.62);
                    lateralSpeed = 0; // Keep car straight after impact!
                    armor -= (v.isPolice ? 24 : 28) * impactMult;
                    combo = 1;
                    recoveryShield = 1.5;
                    shakeIntensity = 14;
                    flashColor = new Color(255, 35, 35);
                    flashAlpha = 0.42;
                    spawnCrashSparks(playerWorldX, playerZ + 2);
                    soundEngine.triggerCrash();
                    triggerBanner("IMPACT! 1.5s RECOVERY SHIELD", new Color(255, 195, 60));

                    if (armor <= 0) {
                        armor = 0;
                        triggerGameOver(v.oncoming ? "HEAD-ON COLLISION!" : (v.isPolice ? "BUSTED BY INTERCEPTOR!" : "VEHICLE WRECKED!"));
                        return;
                    }
                }
            } else if (!v.nearMissed && dz < hitL + 3.8 && dx < hitW + 2.3 && speed > 78) {
                v.nearMissed = true;
                int bonusStep = v.oncoming ? 2 : 1;
                combo = Math.min(12, combo + bonusStep);
                comboTimer = 4.2;
                nitro = Math.min(100, nitro + (v.oncoming ? 26 : 16));
                int pts = (v.oncoming ? 450 : 250) * combo;
                score += pts;
                triggerBanner((v.oncoming ? "ONCOMING NEAR MISS! x" : "NEAR MISS! x") + combo + " (+" + pts + ")", new Color(0, 245, 255));
                soundEngine.triggerTone(960.0, 2800);
            }
        }

        // Update Barriers
        Iterator<RoadBarrier> bIt = barriers.iterator();
        while (bIt.hasNext()) {
            RoadBarrier b = bIt.next();
            if (b.z < playerZ - 25) {
                bIt.remove();
                continue;
            }
            if (!b.hit && Math.abs(b.z - playerZ) < 2.6 && Math.abs(b.laneOffset - roadOffset) < (b.width * 0.5 + 1.0)) {
                b.hit = true;
                if (selectedCarIndex == 2 && boosting) {
                    score += 350 * combo;
                    shakeIntensity = 9;
                    spawnCrashSparks(b.getWorldX(), b.z);
                    soundEngine.triggerCrash();
                } else if (recoveryShield <= 0) {
                    speed = Math.max(55.0, speed * 0.65);
                    lateralSpeed = 0;
                    armor -= (selectedDifficulty == Difficulty.HARD ? 32 : 24);
                    combo = 1;
                    recoveryShield = 1.5;
                    shakeIntensity = 13;
                    flashColor = new Color(255, 110, 20);
                    flashAlpha = 0.38;
                    spawnCrashSparks(b.getWorldX(), b.z);
                    soundEngine.triggerCrash();
                    triggerBanner("BARRIER HIT! 1.5s RECOVERY SHIELD", new Color(255, 195, 60));
                    if (armor <= 0) {
                        armor = 0;
                        triggerGameOver("SMASHED INTO ROADBLOCK!");
                        return;
                    }
                }
            }
        }

        // Update Boost Gates
        Iterator<BoostGate> gIt = gates.iterator();
        while (gIt.hasNext()) {
            BoostGate gate = gIt.next();
            if (gate.z < playerZ - 25) {
                gIt.remove();
                continue;
            }
            if (!gate.collected && Math.abs(gate.z - playerZ) < 3.6 && Math.abs(gate.laneOffset - roadOffset) < 3.4) {
                gate.collected = true;
                nitro = Math.min(100, nitro + 40);
                armor = Math.min(spec.maxArmor, armor + 14);
                score += 300 * combo;
                flashColor = new Color(0, 220, 255);
                flashAlpha = 0.20;
                triggerBanner("TURBO GATE! +NITRO & +ARMOR", new Color(80, 255, 220));
                soundEngine.triggerTone(1040.0, 3000);
            }
        }

        sparks.forEach(s -> s.update(dt));
        sparks.removeIf(s -> s.life <= 0);

        if (shakeIntensity > 0) shakeIntensity *= 0.85;
        if (flashAlpha > 0) flashAlpha = Math.max(0, flashAlpha - dt * 1.45);
        if (bannerTimer > 0) bannerTimer -= dt;

        soundEngine.update(speed / spec.maxSpeed, drifting, boosting);
    }

    private void spawnTrafficAhead() {
        double gap = Math.max(20.0, selectedDifficulty.spawnGap - heatLevel * 2.2) + rng.nextDouble() * 18.0;
        nextTrafficZ += gap;

        int lane = rng.nextInt(4); // -9.6, -3.2, +3.2, +9.6
        double laneOffset = -9.6 + lane * 6.4;

        boolean oncoming = false;
        if (selectedDifficulty.oncomingChance > 0 && (lane == 0 || (selectedDifficulty == Difficulty.HARD && lane == 1))) {
            oncoming = rng.nextDouble() < selectedDifficulty.oncomingChance;
        }

        boolean spawnPolice = !oncoming && (heatLevel >= 1 && rng.nextDouble() < (selectedDifficulty == Difficulty.HARD ? 0.26 : 0.15));
        int type = spawnPolice ? 3 : rng.nextInt(3);

        double vSpeed;
        if (oncoming) {
            vSpeed = -(55 + rng.nextDouble() * (selectedDifficulty == Difficulty.HARD ? 36 : 20));
        } else {
            vSpeed = (type == 2 ? 38 : 52) + rng.nextDouble() * (20 + heatLevel * 3.2);
        }

        traffic.add(new TrafficVehicle(nextTrafficZ, vSpeed, type, laneOffset, oncoming));
    }

    private void spawnBarrierAhead() {
        double spacing = (selectedDifficulty == Difficulty.HARD ? 115 : (selectedDifficulty == Difficulty.MEDIUM ? 160 : 215));
        nextBarrierZ += spacing + rng.nextDouble() * 90;
        if (rng.nextDouble() > selectedDifficulty.barrierChance) return;

        int lane = rng.nextInt(4);
        double laneOffset = -9.6 + lane * 6.4;
        barriers.add(new RoadBarrier(nextBarrierZ, laneOffset, 4.3));
    }

    private void spawnGateAhead() {
        nextGateZ += 270 + rng.nextDouble() * 140;
        double offset = (rng.nextInt(3) - 1) * 6.4;
        gates.add(new BoostGate(nextGateZ, offset));
    }

    private void triggerBanner(String text, Color col) {
        bannerText = text;
        bannerColor = col;
        bannerTimer = 1.85;
    }

    private void triggerGameOver(String reason) {
        state = State.GAME_OVER;
        gameOverReason = reason;
        if (score > highScore) highScore = score;
        soundEngine.update(0, false, false);
    }

    // Gentle, sweeping highway curves (Smooth to read and fun to steer)
    private double getRoadCenterX(double z) {
        double mult = (state == State.MENU) ? 0.8 : selectedDifficulty.curveMult;
        return (Math.sin(z * 0.0036) * 42.0 + Math.sin(z * 0.0015) * 26.0) * mult;
    }

    private double getRoadSlope(double z) {
        return (getRoadCenterX(z + 6.0) - getRoadCenterX(z - 6.0)) / 12.0;
    }

    private double getRoadHeightY(double z) {
        double mult = (state == State.MENU) ? 0.8 : (0.8 + selectedDifficulty.curveMult * 0.22);
        return (Math.sin(z * 0.0052) * 6.5 + Math.sin(z * 0.0022) * 4.5) * mult;
    }

    private void spawnDriftSparks() {
        double px = getRoadCenterX(playerZ) + roadOffset;
        for (int i = 0; i < 2; i++) {
            double side = (i == 0 ? -1.0 : 1.0);
            sparks.add(new SparkParticle(
                px + side, getRoadHeightY(playerZ) + 0.15, playerZ - 1.8,
                (rng.nextDouble() - 0.5) * 6, 2.5 + rng.nextDouble() * 3.5, -12,
                new Color(255, 200, 65), 0.35
            ));
        }
    }

    private void spawnExhaustFlame() {
        double px = getRoadCenterX(playerZ) + roadOffset;
        for (int i = 0; i < 2; i++) {
            double side = (i == 0 ? -0.65 : 0.65);
            sparks.add(new SparkParticle(
                px + side, getRoadHeightY(playerZ) + 0.42, playerZ - 2.3,
                (rng.nextDouble() - 0.5) * 1.8, (rng.nextDouble() - 0.5) * 1.5, speed - 28,
                i == 0 ? new Color(0, 235, 255) : new Color(130, 250, 255), 0.18
            ));
        }
    }

    private void spawnWallSparks(double wx, double wz) {
        for (int i = 0; i < 6; i++) {
            sparks.add(new SparkParticle(
                wx, getRoadHeightY(wz) + 0.6, wz,
                (rng.nextDouble() - 0.5) * 14, 4 + rng.nextDouble() * 8, (rng.nextDouble() - 0.5) * 14,
                new Color(255, 220, 90), 0.38
            ));
        }
    }

    private void spawnCrashSparks(double cx, double cz) {
        for (int i = 0; i < 26; i++) {
            sparks.add(new SparkParticle(
                cx, getRoadHeightY(cz) + 1.0, cz,
                (rng.nextDouble() - 0.5) * 26, 6 + rng.nextDouble() * 14, (rng.nextDouble() - 0.5) * 26,
                i % 2 == 0 ? new Color(255, 90, 30) : new Color(255, 230, 80), 0.65
            ));
        }
    }

    // =========================================================================
    // TRUE 3D SOFTWARE RENDERER (Sunset Coastline Aesthetic)
    // =========================================================================
    private static class Vec3 {
        double x, y, z;
        Vec3(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
    }

    private static class RenderPoly {
        int[] xs, ys;
        int count;
        Color color;
        double avgZ;
        boolean outline;

        RenderPoly(int[] xs, int[] ys, int count, Color color, double avgZ, boolean outline) {
            this.xs = xs;
            this.ys = ys;
            this.count = count;
            this.color = color;
            this.avgZ = avgZ;
            this.outline = outline;
        }
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        if (shakeIntensity > 0.4 && state == State.PLAYING) {
            g2.translate((rng.nextDouble() - 0.5) * shakeIntensity, (rng.nextDouble() - 0.5) * shakeIntensity);
        }

        double countdownPull = (state == State.COUNTDOWN) ? Math.max(0, countdownTimer - 1.0) * 3.2 : 0.0;
        double playerWorldX = getRoadCenterX(playerZ) + roadOffset;
        double playerY = getRoadHeightY(playerZ);
        double roadSlope = getRoadSlope(playerZ);

        // Camera stays locked cleanly behind the player along the road tangent!
        double camYaw = Math.atan(roadSlope) * 0.72;
        double camX = hoodCamera ? playerWorldX : playerWorldX - Math.sin(camYaw) * 10.5;
        double camY = hoodCamera ? playerY + 1.55 : playerY + 4.35 + countdownPull * 0.45;
        double camZ = hoodCamera ? playerZ + 0.8 : playerZ - 10.5 - countdownPull;

        double lookAheadZ = playerZ + 40.0;
        double lookTargetY = getRoadHeightY(lookAheadZ) + (hoodCamera ? 1.1 : 1.4);
        double camPitch = Math.atan2(lookTargetY - camY, lookAheadZ - camZ) + carPitch * 0.35;
        double camRoll = carRoll * 0.65;
        double fovScale = (WIDTH * 0.68) * (boosting ? 0.88 : 1.0);

        Color fogColor = (selectedDifficulty == Difficulty.HARD) ? new Color(95, 32, 58) : new Color(75, 42, 92);
        drawBackdrop(g2, camPitch, camYaw, fogColor);

        List<RenderPoly> polyBuffer = new ArrayList<>(1800);

        // 1. Render 3D Highway Segments, Coastal Terrain & Scenic Landmarks
        double startZ = Math.floor(camZ / SEGMENT_LEN) * SEGMENT_LEN;
        int numSegments = (int) (FAR_PLANE / SEGMENT_LEN);

        for (int i = 0; i < numSegments; i++) {
            double z1 = startZ + i * SEGMENT_LEN;
            double z2 = z1 + SEGMENT_LEN;
            if (z2 <= camZ + NEAR_PLANE) continue;

            int segIndex = (int) Math.floor(z1 / SEGMENT_LEN);
            boolean alt = (segIndex & 1) == 0;

            double x1 = getRoadCenterX(z1);
            double y1 = getRoadHeightY(z1);
            double x2 = getRoadCenterX(z2);
            double y2 = getRoadHeightY(z2);

            // Lush Sunset Valley / Coastal Grass Terrain
            Color groundCol = alt ? new Color(24, 52, 48) : new Color(30, 62, 56);
            addQuad3D(polyBuffer,
                new Vec3(x1 - 180, y1 - 0.15, z1), new Vec3(x1 + 180, y1 - 0.15, z1),
                new Vec3(x2 + 180, y2 - 0.15, z2), new Vec3(x2 - 180, y2 - 0.15, z2),
                groundCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            // Crisp Red/White Racing Curbs
            Color curbCol = alt ? new Color(225, 45, 65) : new Color(242, 245, 250);
            addQuad3D(polyBuffer,
                new Vec3(x1 - SHOULDER_WIDTH, y1, z1), new Vec3(x1 + SHOULDER_WIDTH, y1, z1),
                new Vec3(x2 + SHOULDER_WIDTH, y2, z2), new Vec3(x2 - SHOULDER_WIDTH, y2, z2),
                curbCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            // High-Contrast Asphalt Road Surface
            Color roadCol = alt ? new Color(38, 42, 52) : new Color(45, 50, 62);
            addQuad3D(polyBuffer,
                new Vec3(x1 - ROAD_HALF_WIDTH, y1 + 0.02, z1), new Vec3(x1 + ROAD_HALF_WIDTH, y1 + 0.02, z1),
                new Vec3(x2 + ROAD_HALF_WIDTH, y2 + 0.02, z2), new Vec3(x2 - ROAD_HALF_WIDTH, y2 + 0.02, z2),
                roadCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            // Checkered Start Line
            if (segIndex == 0) {
                for (int c = 0; c < 8; c++) {
                    double bx1 = -ROAD_HALF_WIDTH + c * (ROAD_HALF_WIDTH * 2 / 8.0);
                    double bx2 = bx1 + (ROAD_HALF_WIDTH * 2 / 8.0);
                    Color checkCol = (c % 2 == 0) ? Color.WHITE : new Color(20, 22, 28);
                    addQuad3D(polyBuffer,
                        new Vec3(x1 + bx1, y1 + 0.06, z1 + 3), new Vec3(x1 + bx2, y1 + 0.06, z1 + 3),
                        new Vec3(x2 + bx2, y2 + 0.06, z1 + 7), new Vec3(x2 + bx1, y2 + 0.06, z1 + 7),
                        checkCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                }
            }

            // Center Divider
            Color centerCol = (selectedDifficulty != Difficulty.EASY) ? new Color(255, 95, 50) : new Color(255, 205, 55);
            addQuad3D(polyBuffer,
                new Vec3(x1 - 0.26, y1 + 0.05, z1), new Vec3(x1 + 0.26, y1 + 0.05, z1),
                new Vec3(x2 + 0.26, y2 + 0.05, z2), new Vec3(x2 - 0.26, y2 + 0.05, z2),
                centerCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            // Crisp Lane Lines
            if (alt) {
                for (double laneX : new double[]{-6.4, 6.4}) {
                    addQuad3D(polyBuffer,
                        new Vec3(x1 + laneX - 0.18, y1 + 0.05, z1), new Vec3(x1 + laneX + 0.18, y1 + 0.05, z1),
                        new Vec3(x2 + laneX + 0.18, y2 + 0.05, z2), new Vec3(x2 + laneX - 0.18, y2 + 0.05, z2),
                        new Color(235, 240, 250), false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                }
            }

            // 3D Steel Guardrails
            Color railCol = alt ? new Color(155, 168, 185) : new Color(115, 128, 145);
            addQuad3D(polyBuffer,
                new Vec3(x1 - ROAD_HALF_WIDTH - 0.4, y1, z1), new Vec3(x1 - ROAD_HALF_WIDTH - 0.4, y1 + 1.1, z1),
                new Vec3(x2 - ROAD_HALF_WIDTH - 0.4, y2 + 1.1, z2), new Vec3(x2 - ROAD_HALF_WIDTH - 0.4, y2, z2),
                railCol, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            addQuad3D(polyBuffer,
                new Vec3(x1 + ROAD_HALF_WIDTH + 0.4, y1, z1), new Vec3(x1 + ROAD_HALF_WIDTH + 0.4, y1 + 1.1, z1),
                new Vec3(x2 + ROAD_HALF_WIDTH + 0.4, y2 + 1.1, z2), new Vec3(x2 + ROAD_HALF_WIDTH + 0.4, y2, z2),
                railCol, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            // Highway Light Poles every 4 segments
            if (Math.abs(segIndex) % 4 == 0) {
                Color lampGlow = new Color(255, 225, 145);
                addBox3D(polyBuffer, x1 - ROAD_HALF_WIDTH - 1.1, y1, z1, 0.35, 7.2, 0.35, new Color(75, 85, 105), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, x1 - ROAD_HALF_WIDTH + 0.3, y1 + 7.0, z1, 2.8, 0.25, 0.45, lampGlow, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

                addBox3D(polyBuffer, x1 + ROAD_HALF_WIDTH + 1.1, y1, z1, 0.35, 7.2, 0.35, new Color(75, 85, 105), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, x1 + ROAD_HALF_WIDTH - 0.3, y1 + 7.0, z1, 2.8, 0.25, 0.45, lampGlow, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            }

            // Scenic Roadside Palm Trees & Coastal Towers
            if (Math.abs(segIndex) % 5 == 0) {
                // Stylized 3D Palm Trees
                for (double side : new double[]{-24.0, 24.0}) {
                    addBox3D(polyBuffer, x1 + side, y1, z1, 0.65, 8.5, 0.65, new Color(115, 75, 45), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                    addBox3D(polyBuffer, x1 + side, y1 + 8.2, z1, 4.8, 1.1, 4.8, new Color(35, 145, 75), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                    addBox3D(polyBuffer, x1 + side, y1 + 9.1, z1, 2.8, 0.9, 2.8, new Color(55, 175, 90), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                }
            }
            if (Math.abs(segIndex) % 9 == 0) {
                double hLeft = 26 + (Math.abs(segIndex * 17) % 34);
                double hRight = 28 + (Math.abs(segIndex * 31) % 36);
                addBox3D(polyBuffer, x1 - 44, y1, z1, 14, hLeft, 14, new Color(36, 44, 68), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, x1 - 36.8, y1 + hLeft * 0.45, z1, 0.3, hLeft * 0.72, 8.5, new Color(255, 215, 120), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

                addBox3D(polyBuffer, x1 + 44, y1, z1, 14, hRight, 14, new Color(42, 50, 76), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, x1 + 36.8, y1 + hRight * 0.45, z1, 0.3, hRight * 0.72, 8.5, new Color(255, 215, 120), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            }
        }

        // 2. Render Turbo Boost Gates
        double pulse = Math.sin(animTime * 7.0) * 0.35;
        for (BoostGate gate : gates) {
            if (gate.collected || gate.z < camZ + NEAR_PLANE || gate.z > camZ + FAR_PLANE) continue;
            double gx = gate.getWorldX();
            double gy = getRoadHeightY(gate.z);
            Color c = new Color(0, 245, 225, 220);
            addBox3D(polyBuffer, gx - 2.6, gy, gate.z, 0.45, 4.2 + pulse, 0.45, c, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            addBox3D(polyBuffer, gx + 2.6, gy, gate.z, 0.45, 4.2 + pulse, 0.45, c, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            addBox3D(polyBuffer, gx, gy + 4.0 + pulse, gate.z, 5.6, 0.48, 0.48, c, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
        }

        // 3. Render Hazard Road Barriers
        for (RoadBarrier b : barriers) {
            if (b.hit || b.z < camZ + NEAR_PLANE || b.z > camZ + FAR_PLANE) continue;
            double bx = b.getWorldX();
            double by = getRoadHeightY(b.z);
            addBox3D(polyBuffer, bx, by, b.z, b.width, 1.35, 1.1, new Color(235, 95, 25), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            addBox3D(polyBuffer, bx - 1.1, by + 1.35, b.z, 0.45, 0.35, 0.45, ((int) (animTime * 6) % 2 == 0) ? Color.YELLOW : Color.RED, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            addBox3D(polyBuffer, bx + 1.1, by + 1.35, b.z, 0.45, 0.35, 0.45, ((int) (animTime * 6) % 2 == 0) ? Color.RED : Color.YELLOW, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
        }

        // 4. Render 3D Traffic Vehicles
        for (TrafficVehicle v : traffic) {
            if (v.z < camZ + NEAR_PLANE - 4 || v.z > camZ + FAR_PLANE) continue;
            double vx = v.getWorldX();
            double vy = getRoadHeightY(v.z);
            double vYaw = Math.atan(getRoadSlope(v.z)) + v.laneYaw;
            addVehicleMesh3D(polyBuffer, vx, vy, v.z, v.width, v.height, v.length, vYaw,
                v.primary, v.accent, v.isPolice, false, v.oncoming, fogColor,
                camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
        }

        // 5. Render Player 3D Car
        boolean showPlayerMesh = (recoveryShield <= 0) || (((int) (recoveryShield * 16)) % 2 == 0);
        if (!hoodCamera && state != State.GAME_OVER && showPlayerMesh) {
            CarSpec spec = garage[selectedCarIndex];
            double engineVib = (state == State.COUNTDOWN && (keys[KeyEvent.VK_W] || keys[KeyEvent.VK_UP])) ? 0.04 : 0.02;
            double bounce = Math.sin(animTime * (18 + speed * 0.35)) * engineVib;
            Color bodyCol = (recoveryShield > 0) ? new Color(110, 240, 255) : (boosting ? new Color(0, 215, 255) : spec.primary);
            addVehicleMesh3D(polyBuffer, playerWorldX, playerY + bounce, playerZ, 2.25, 1.26, 4.45, carVisualYaw,
                bodyCol, spec.accent, false, true, false, fogColor,
                camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
        }

        // 6. Render Sparks & Exhaust Flames
        for (SparkParticle s : sparks) {
            if (s.z < camZ + NEAR_PLANE) continue;
            addBox3D(polyBuffer, s.x, s.y, s.z, 0.26, 0.26, 0.26, s.color, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
        }

        // Depth-Sort All Polygons Back-to-Front
        polyBuffer.sort((a, b) -> Double.compare(b.avgZ, a.avgZ));

        for (RenderPoly p : polyBuffer) {
            g2.setColor(p.color);
            g2.fillPolygon(p.xs, p.ys, p.count);
            if (p.outline) {
                g2.setColor(new Color(0, 0, 0, 55));
                g2.drawPolygon(p.xs, p.ys, p.count);
            }
        }

        if (boosting && state == State.PLAYING) drawSpeedLines(g2);

        if (flashAlpha > 0.01) {
            g2.setColor(new Color(flashColor.getRed(), flashColor.getGreen(), flashColor.getBlue(), (int) (flashAlpha * 255)));
            g2.fillRect(0, 0, WIDTH, HEIGHT);
        }

        g2.setTransform(new AffineTransform());

        if (state == State.MENU) {
            drawMenuOverlay(g2);
        } else {
            drawHUD(g2);
            if (state == State.COUNTDOWN) {
                drawCountdownOverlay(g2);
            } else if (state == State.PAUSED) {
                drawPauseOverlay(g2);
            } else if (state == State.GAME_OVER) {
                drawGameOverOverlay(g2);
            }
        }
    }

    private void drawBackdrop(Graphics2D g2, double camPitch, double camYaw, Color fogColor) {
        int horizonY = (int) (HEIGHT * 0.46 + Math.tan(camPitch) * 420);
        horizonY = Math.max(80, Math.min(HEIGHT - 80, horizonY));

        // Warm Golden Sunset Sky Gradient
        Color topSky = (selectedDifficulty == Difficulty.HARD) ? new Color(26, 12, 34) : new Color(22, 36, 78);
        Color midSky = (selectedDifficulty == Difficulty.HARD) ? new Color(135, 38, 65) : new Color(165, 75, 95);
        g2.setPaint(new GradientPaint(0, 0, topSky, 0, horizonY, midSky));
        g2.fillRect(0, 0, WIDTH, horizonY + 12);

        // Glowing Sunset Disc
        int sunX = (int) (WIDTH / 2.0 - camYaw * 350);
        g2.setPaint(new GradientPaint(0, horizonY - 90, new Color(255, 235, 110), 0, horizonY + 30, new Color(255, 85, 95)));
        g2.fillOval(sunX - 85, horizonY - 85, 170, 170);

        // Layered Distant Mountain Silhouette
        g2.setColor(new Color(38, 28, 56));
        int shift = (int) (camYaw * 180);
        int[] mx = {-200, -100 - shift, 120 - shift, 310 - shift, 520 - shift, 740 - shift, 960 - shift, 1200 - shift, WIDTH + 200};
        int[] my = {horizonY + 10, horizonY - 45, horizonY - 95, horizonY - 40, horizonY - 110, horizonY - 55, horizonY - 85, horizonY - 35, horizonY + 10};
        g2.fillPolygon(mx, my, mx.length);

        // Ground fill below horizon
        g2.setColor(new Color(22, 48, 44));
        g2.fillRect(0, horizonY, WIDTH, HEIGHT - horizonY);
    }

    private void addVehicleMesh3D(List<RenderPoly> buf, double cx, double cy, double cz,
                                  double w, double h, double len, double yaw,
                                  Color primary, Color accent, boolean isPolice, boolean isPlayer, boolean oncoming, Color fogColor,
                                  double camX, double camY, double camZ, double camYaw, double camPitch, double camRoll, double fov) {
        addRotatedBox3D(buf, cx, cy + 0.03, cz, w * 1.12, 0.02, len * 1.06, yaw, new Color(10, 14, 20, 170), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);

        double wheelOffsetX = w * 0.48;
        double wheelOffsetZ = len * 0.32;
        double cos = Math.cos(yaw), sin = Math.sin(yaw);
        for (double sx : new double[]{-wheelOffsetX, wheelOffsetX}) {
            for (double sz : new double[]{-wheelOffsetZ, wheelOffsetZ}) {
                double wx = cx + sx * cos + sz * sin;
                double wz = cz - sx * sin + sz * cos;
                addRotatedBox3D(buf, wx, cy, wz, 0.34, 0.56, 0.80, yaw, new Color(18, 20, 26), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
            }
        }

        double bodyH = h * 0.56;
        addRotatedBox3D(buf, cx, cy + 0.26, cz, w, bodyH, len, yaw, primary, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);

        double cabLen = len * (len > 6.5 ? 0.28 : 0.52);
        double cabZOffset = len > 6.5 ? len * 0.28 : -len * 0.05;
        double cabX = cx + Math.sin(yaw) * cabZOffset;
        double cabZ = cz + Math.cos(yaw) * cabZOffset;
        Color cabCol = len > 6.5 ? accent : primary.darker();
        addRotatedBox3D(buf, cabX, cy + 0.26 + bodyH, cabZ, w * 0.82, h * 0.44, cabLen, yaw, cabCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);

        double glassZOffset = oncoming ? (cabZOffset + cabLen * 0.51) : (cabZOffset - cabLen * 0.51);
        double gx = cx + Math.sin(yaw) * glassZOffset;
        double gz = cz + Math.cos(yaw) * glassZOffset;
        addRotatedBox3D(buf, gx, cy + 0.32 + bodyH, gz, w * 0.70, h * 0.32, 0.12, yaw, new Color(18, 26, 42), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);

        if (isPlayer) {
            double spX = cx - Math.sin(yaw) * (len * 0.44);
            double spZ = cz - Math.cos(yaw) * (len * 0.44);
            addRotatedBox3D(buf, spX, cy + 0.26 + bodyH + 0.36, spZ, w * 0.98, 0.14, 0.35, yaw, accent, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
            addRotatedBox3D(buf, cx, cy + 0.06, cz, w * 0.88, 0.06, len * 0.88, yaw, boosting ? Color.CYAN : accent, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
        }

        double nearFaceZOffset = oncoming ? (len * 0.505) : (-len * 0.505);
        double lightX = cx + Math.sin(yaw) * nearFaceZOffset;
        double lightZ = cz + Math.cos(yaw) * nearFaceZOffset;
        double rightX = Math.cos(yaw) * (w * 0.32);
        double rightZ = -Math.sin(yaw) * (w * 0.32);

        Color lightCol;
        if (oncoming) {
            lightCol = new Color(255, 255, 215);
        } else if (isPlayer && (keys[KeyEvent.VK_S] || keys[KeyEvent.VK_DOWN])) {
            lightCol = new Color(255, 145, 145);
        } else {
            lightCol = new Color(255, 25, 45);
        }

        addRotatedBox3D(buf, lightX - rightX, cy + 0.50, lightZ - rightZ, 0.58, 0.24, 0.14, yaw, lightCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
        addRotatedBox3D(buf, lightX + rightX, cy + 0.50, lightZ + rightZ, 0.58, 0.24, 0.14, yaw, lightCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);

        if (isPolice) {
            boolean flash = (System.currentTimeMillis() / 120) % 2 == 0;
            addRotatedBox3D(buf, cx - 0.45, cy + h + 0.36, cz, 0.68, 0.24, 0.36, yaw, flash ? Color.RED : Color.BLUE, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
            addRotatedBox3D(buf, cx + 0.45, cy + h + 0.36, cz, 0.68, 0.24, 0.36, yaw, flash ? Color.BLUE : Color.RED, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
        }
    }

    private void addBox3D(List<RenderPoly> buf, double cx, double yBottom, double cz,
                          double w, double h, double d, Color col, Color fogColor,
                          double camX, double camY, double camZ, double camYaw, double camPitch, double camRoll, double fov) {
        addRotatedBox3D(buf, cx, yBottom, cz, w, h, d, 0, col, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
    }

    private void addRotatedBox3D(List<RenderPoly> buf, double cx, double yBottom, double cz,
                                 double w, double h, double d, double yaw, Color col, Color fogColor,
                                 double camX, double camY, double camZ, double camYaw, double camPitch, double camRoll, double fov) {
        double hw = w * 0.5, hd = d * 0.5;
        double cos = Math.cos(yaw), sin = Math.sin(yaw);

        Vec3[] b = new Vec3[4];
        Vec3[] t = new Vec3[4];
        double[][] offsets = {{-hw, -hd}, {hw, -hd}, {hw, hd}, {-hw, hd}};
        for (int i = 0; i < 4; i++) {
            double wx = cx + offsets[i][0] * cos + offsets[i][1] * sin;
            double wz = cz - offsets[i][0] * sin + offsets[i][1] * cos;
            b[i] = new Vec3(wx, yBottom, wz);
            t[i] = new Vec3(wx, yBottom + h, wz);
        }

        addQuad3D(buf, t[0], t[1], t[2], t[3], brighten(col, 1.15), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
        addQuad3D(buf, b[0], b[1], t[1], t[0], col, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
        addQuad3D(buf, b[3], b[0], t[0], t[3], brighten(col, 0.82), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
        addQuad3D(buf, b[1], b[2], t[2], t[1], brighten(col, 0.75), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov);
    }

    private Color brighten(Color c, double factor) {
        int r = Math.min(255, Math.max(0, (int) (c.getRed() * factor)));
        int g = Math.min(255, Math.max(0, (int) (c.getGreen() * factor)));
        int b = Math.min(255, Math.max(0, (int) (c.getBlue() * factor)));
        return new Color(r, g, b, c.getAlpha());
    }

    private Color blendFog(Color base, Color fog, double distZ) {
        if (distZ < 200.0) return base;
        double t = Math.min(0.85, Math.max(0.0, (distZ - 200.0) / (FAR_PLANE - 200.0)));
        int r = (int) (base.getRed() * (1 - t) + fog.getRed() * t);
        int g = (int) (base.getGreen() * (1 - t) + fog.getGreen() * t);
        int b = (int) (base.getBlue() * (1 - t) + fog.getBlue() * t);
        return new Color(r, g, b, base.getAlpha());
    }

    private void addQuad3D(List<RenderPoly> buf, Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, Color col, boolean outline, Color fogColor,
                           double camX, double camY, double camZ, double camYaw, double camPitch, double camRoll, double fov) {
        Vec3[] camPts = {
            toCameraSpace(p0, camX, camY, camZ, camYaw, camPitch, camRoll),
            toCameraSpace(p1, camX, camY, camZ, camYaw, camPitch, camRoll),
            toCameraSpace(p2, camX, camY, camZ, camYaw, camPitch, camRoll),
            toCameraSpace(p3, camX, camY, camZ, camYaw, camPitch, camRoll)
        };

        List<Vec3> clipped = new ArrayList<>(5);
        for (int i = 0; i < 4; i++) {
            Vec3 curr = camPts[i];
            Vec3 prev = camPts[(i + 3) % 4];
            boolean currIn = curr.z >= NEAR_PLANE;
            boolean prevIn = prev.z >= NEAR_PLANE;

            if (currIn != prevIn) {
                double t = (NEAR_PLANE - prev.z) / (curr.z - prev.z);
                clipped.add(new Vec3(prev.x + t * (curr.x - prev.x), prev.y + t * (curr.y - prev.y), NEAR_PLANE));
            }
            if (currIn) clipped.add(curr);
        }

        if (clipped.size() < 3) return;

        int n = clipped.size();
        int[] xs = new int[n];
        int[] ys = new int[n];
        double sumZ = 0;

        for (int i = 0; i < n; i++) {
            Vec3 v = clipped.get(i);
            sumZ += v.z;
            xs[i] = (int) (WIDTH * 0.5 + (v.x / v.z) * fov);
            ys[i] = (int) (HEIGHT * 0.46 - (v.y / v.z) * fov);
        }

        double avgZ = sumZ / n;
        Color shaded = blendFog(col, fogColor, avgZ);
        buf.add(new RenderPoly(xs, ys, n, shaded, avgZ, outline && avgZ < 240.0));
    }

    private Vec3 toCameraSpace(Vec3 p, double camX, double camY, double camZ, double yaw, double pitch, double roll) {
        double dx = p.x - camX;
        double dy = p.y - camY;
        double dz = p.z - camZ;

        double cosY = Math.cos(-yaw), sinY = Math.sin(-yaw);
        double x1 = dx * cosY + dz * sinY;
        double z1 = -dx * sinY + dz * cosY;

        double cosP = Math.cos(-pitch), sinP = Math.sin(-pitch);
        double y2 = dy * cosP - z1 * sinP;
        double z2 = dy * sinP + z1 * cosP;

        double cosR = Math.cos(roll), sinR = Math.sin(roll);
        double x3 = x1 * cosR - y2 * sinR;
        double y3 = x1 * sinR + y2 * cosR;

        return new Vec3(x3, y3, z2);
    }

    // =========================================================================
    // UI / UX: COUNTDOWN, RADAR HUD, ARC SPEEDOMETER, MENUS
    // =========================================================================
    private void drawCountdownOverlay(Graphics2D g2) {
        int num = (int) Math.ceil(countdownTimer);
        String text = (num >= 1) ? String.valueOf(num) : "GO!";
        double frac = countdownTimer - Math.floor(countdownTimer);
        int fontSize = (int) (96 + frac * 44);

        g2.setFont(new Font("SansSerif", Font.BOLD, fontSize));
        FontMetrics fm = g2.getFontMetrics();
        int tx = (WIDTH - fm.stringWidth(text)) / 2;
        int ty = HEIGHT / 2 - 20;

        g2.setColor(new Color(8, 12, 24, 195));
        g2.fillRoundRect(WIDTH / 2 - 125, ty - 110, 250, 140, 28, 28);
        g2.setColor(num == 1 ? new Color(255, 210, 50) : (num >= 2 ? new Color(255, 60, 85) : new Color(70, 255, 145)));
        g2.setStroke(new BasicStroke(4f));
        g2.drawRoundRect(WIDTH / 2 - 125, ty - 110, 250, 140, 28, 28);
        g2.setStroke(new BasicStroke(1f));

        g2.drawString(text, tx, ty);

        g2.setFont(new Font("SansSerif", Font.BOLD, 15));
        g2.setColor(Color.WHITE);
        String tip = "HOLD [W] OR [UP ARROW] FOR A TURBO LAUNCH!";
        g2.drawString(tip, (WIDTH - g2.getFontMetrics().stringWidth(tip)) / 2, ty + 62);
    }

    private void drawSpeedLines(Graphics2D g2) {
        g2.setColor(new Color(0, 235, 255, 95));
        g2.setStroke(new BasicStroke(2f));
        for (int i = 0; i < 24; i++) {
            double angle = rng.nextDouble() * Math.PI * 2;
            int r1 = 290 + rng.nextInt(140);
            int r2 = r1 + 95 + rng.nextInt(95);
            g2.drawLine(
                WIDTH / 2 + (int) (Math.cos(angle) * r1),
                HEIGHT / 2 + (int) (Math.sin(angle) * r1),
                WIDTH / 2 + (int) (Math.cos(angle) * r2),
                HEIGHT / 2 + (int) (Math.sin(angle) * r2)
            );
        }
        g2.setStroke(new BasicStroke(1f));
    }

    private void drawHUD(Graphics2D g2) {
        CarSpec spec = garage[selectedCarIndex];

        // Top-Left Score & Multiplier Pill
        g2.setColor(new Color(10, 14, 26, 215));
        g2.fillRoundRect(18, 16, 285, 72, 16, 16);
        g2.setColor(new Color(255, 255, 255, 35));
        g2.drawRoundRect(18, 16, 285, 72, 16, 16);

        g2.setFont(new Font("SansSerif", Font.BOLD, 22));
        g2.setColor(Color.WHITE);
        g2.drawString(String.format("%,d", score), 34, 46);
        g2.setFont(new Font("SansSerif", Font.BOLD, 11));
        g2.setColor(selectedDifficulty.color);
        g2.drawString(selectedDifficulty.label + " • HEAT LV." + heatLevel, 34, 68);

        if (combo > 1) {
            g2.setColor(new Color(0, 235, 255, 45));
            g2.fillRoundRect(205, 26, 82, 32, 10, 10);
            g2.setFont(new Font("SansSerif", Font.BOLD, 18));
            g2.setColor(new Color(0, 245, 255));
            g2.drawString("x" + combo, 230, 48);
        }

        // Top-Center Checkpoint Timer + Progress Bar + Lane Proximity Radar
        int centerW = 370;
        int centerX = (WIDTH - centerW) / 2;
        g2.setColor(new Color(10, 14, 26, 220));
        g2.fillRoundRect(centerX, 16, centerW, 84, 16, 16);
        g2.setColor(checkpointTime < 7.0 ? new Color(255, 60, 80, 180) : new Color(0, 220, 255, 90));
        g2.drawRoundRect(centerX, 16, centerW, 84, 16, 16);

        g2.setFont(new Font("SansSerif", Font.BOLD, 11));
        g2.setColor(Color.LIGHT_GRAY);
        g2.drawString("TIME LEFT", centerX + 18, 34);
        g2.setFont(new Font("SansSerif", Font.BOLD, 28));
        g2.setColor(checkpointTime < 7.0 ? new Color(255, 60, 80) : new Color(90, 255, 150));
        g2.drawString(String.format("%.1fs", checkpointTime), centerX + 18, 64);

        double cpProgress = Math.max(0, Math.min(1.0, (playerZ - lastCheckpointZ) / (nextCheckpointZ - lastCheckpointZ)));
        g2.setColor(new Color(38, 46, 68));
        g2.fillRoundRect(centerX + 18, 76, centerW - 36, 8, 4, 4);
        g2.setColor(new Color(80, 255, 160));
        g2.fillRoundRect(centerX + 18, 76, (int) ((centerW - 36) * cpProgress), 8, 4, 4);

        // Live 4-Lane Forward Radar
        int radX = centerX + 148, radY = 24, radW = 202, radH = 42;
        g2.setColor(new Color(20, 26, 42));
        g2.fillRoundRect(radX, radY, radW, radH, 8, 8);
        g2.setColor(new Color(255, 255, 255, 30));
        g2.drawRoundRect(radX, radY, radW, radH, 8, 8);

        double pRel = Math.max(-1.0, Math.min(1.0, roadOffset / ROAD_HALF_WIDTH));
        int pRadarY = radY + radH / 2 + (int) (pRel * (radH * 0.38));
        g2.setColor(Color.CYAN);
        g2.fillOval(radX + 10, pRadarY - 4, 8, 8);

        for (TrafficVehicle v : traffic) {
            double dz = v.z - playerZ;
            if (dz > 0 && dz < 220) {
                int bx = radX + 16 + (int) ((dz / 220.0) * (radW - 26));
                double vRel = Math.max(-1.0, Math.min(1.0, v.laneOffset / ROAD_HALF_WIDTH));
                int by = radY + radH / 2 + (int) (vRel * (radH * 0.38));
                g2.setColor(v.oncoming ? Color.RED : (v.isPolice ? new Color(90, 150, 255) : Color.ORANGE));
                g2.fillRect(bx - 3, by - 2, 6, 4);
            }
        }
        for (RoadBarrier b : barriers) {
            double dz = b.z - playerZ;
            if (!b.hit && dz > 0 && dz < 220) {
                int bx = radX + 16 + (int) ((dz / 220.0) * (radW - 26));
                double bRel = Math.max(-1.0, Math.min(1.0, b.laneOffset / ROAD_HALF_WIDTH));
                int by = radY + radH / 2 + (int) (bRel * (radH * 0.38));
                g2.setColor(Color.YELLOW);
                g2.fillRect(bx - 2, by - 3, 4, 6);
            }
        }

        // Top-Right Armor & Nitro Gauges
        g2.setColor(new Color(10, 14, 26, 215));
        g2.fillRoundRect(WIDTH - 303, 16, 285, 72, 16, 16);
        g2.setColor(new Color(255, 255, 255, 35));
        g2.drawRoundRect(WIDTH - 303, 16, 285, 72, 16, 16);

        drawBar(g2, "ARMOR", armor / spec.maxArmor * 100.0, WIDTH - 285, 28, new Color(245, 65, 90));
        drawBar(g2, "NITRO", nitro, WIDTH - 285, 56, new Color(0, 210, 255));

        // Bottom-Right Radial Arc Speedometer & Gear Cluster
        int dialCX = WIDTH - 105;
        int dialCY = HEIGHT - 95;
        int dialR = 74;
        g2.setColor(new Color(10, 14, 26, 220));
        g2.fillOval(dialCX - dialR, dialCY - dialR, dialR * 2, dialR * 2);

        g2.setStroke(new BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.setColor(new Color(38, 46, 68));
        g2.draw(new Arc2D.Double(dialCX - dialR + 10, dialCY - dialR + 10, (dialR - 10) * 2, (dialR - 10) * 2, -40, 260, Arc2D.OPEN));

        double speedPct = Math.min(1.0, speed / (spec.maxSpeed * 1.32));
        g2.setColor(boosting ? new Color(0, 240, 255) : new Color(255, 80, 105));
        g2.draw(new Arc2D.Double(dialCX - dialR + 10, dialCY - dialR + 10, (dialR - 10) * 2, (dialR - 10) * 2, 220 - speedPct * 260, speedPct * 260, Arc2D.OPEN));
        g2.setStroke(new BasicStroke(1f));

        int kmh = (int) (speed * 1.68);
        int gear = Math.min(6, Math.max(1, (kmh / 45) + 1));
        g2.setFont(new Font("SansSerif", Font.BOLD, 30));
        g2.setColor(Color.WHITE);
        String kmhStr = String.valueOf(kmh);
        g2.drawString(kmhStr, dialCX - g2.getFontMetrics().stringWidth(kmhStr) / 2, dialCY + 6);

        g2.setFont(new Font("SansSerif", Font.BOLD, 11));
        g2.setColor(Color.LIGHT_GRAY);
        g2.drawString("KM/H • G" + gear, dialCX - 28, dialCY + 24);

        // Bottom-Left Quick Control Hint Pill
        g2.setColor(new Color(10, 14, 26, 185));
        g2.fillRoundRect(18, HEIGHT - 48, 320, 30, 10, 10);
        g2.setFont(new Font("SansSerif", Font.BOLD, 11));
        g2.setColor(new Color(195, 210, 230));
        g2.drawString("[C] " + (hoodCamera ? "HOOD CAM" : "CHASE CAM") + "   •   [P] PAUSE   •   [M] AUDIO", 30, HEIGHT - 29);

        if (bannerTimer > 0 && !bannerText.isEmpty()) {
            g2.setFont(new Font("SansSerif", Font.BOLD, 22));
            FontMetrics fm = g2.getFontMetrics();
            int bw = fm.stringWidth(bannerText) + 36;
            int bx = (WIDTH - bw) / 2;
            g2.setColor(new Color(8, 12, 24, 205));
            g2.fillRoundRect(bx, 112, bw, 38, 12, 12);
            g2.setColor(bannerColor);
            g2.drawRoundRect(bx, 112, bw, 38, 12, 12);
            g2.drawString(bannerText, bx + 18, 138);
        }
    }

    private void drawBar(Graphics2D g2, String label, double pct, int x, int y, Color col) {
        g2.setFont(new Font("SansSerif", Font.BOLD, 11));
        g2.setColor(Color.LIGHT_GRAY);
        g2.drawString(label, x, y + 12);

        int bx = x + 54;
        g2.setColor(new Color(38, 46, 68));
        g2.fillRoundRect(bx, y, 195, 14, 7, 7);
        g2.setColor(col);
        g2.fillRoundRect(bx, y, (int) (195 * Math.max(0, Math.min(100, pct)) / 100.0), 14, 7, 7);
    }

    private void drawMenuOverlay(Graphics2D g2) {
        g2.setColor(new Color(6, 9, 20, 190));
        g2.fillRect(0, 0, WIDTH, HEIGHT);

        g2.setFont(new Font("SansSerif", Font.BOLD, 44));
        g2.setColor(new Color(255, 210, 75));
        String title = "APEX HORIZON 3D";
        g2.drawString(title, (WIDTH - g2.getFontMetrics().stringWidth(title)) / 2, 68);

        g2.setFont(new Font("SansSerif", Font.BOLD, 13));
        g2.setColor(Color.LIGHT_GRAY);
        String dPrompt = "1. CHOOSE DIFFICULTY LEVEL (UP / DOWN ARROWS):";
        g2.drawString(dPrompt, (WIDTH - g2.getFontMetrics().stringWidth(dPrompt)) / 2, 106);

        Difficulty[] diffs = Difficulty.values();
        int dW = 315, dH = 62, dGap = 22;
        int dStartX = (WIDTH - (dW * 3 + dGap * 2)) / 2;

        for (int i = 0; i < diffs.length; i++) {
            Difficulty d = diffs[i];
            int dx = dStartX + i * (dW + dGap);
            int dy = 118;
            boolean isSel = (d == selectedDifficulty);

            g2.setColor(isSel ? new Color(26, 36, 64, 245) : new Color(14, 18, 34, 210));
            g2.fillRoundRect(dx, dy, dW, dH, 14, 14);
            g2.setStroke(new BasicStroke(isSel ? 3f : 1f));
            g2.setColor(isSel ? d.color : new Color(60, 75, 105));
            g2.drawRoundRect(dx, dy, dW, dH, 14, 14);
            g2.setStroke(new BasicStroke(1f));

            g2.setFont(new Font("SansSerif", Font.BOLD, 20));
            g2.setColor(isSel ? d.color : Color.GRAY);
            g2.drawString(d.label, dx + 16, dy + 26);

            g2.setFont(new Font("SansSerif", Font.BOLD, 11));
            g2.setColor(isSel ? Color.WHITE : Color.DARK_GRAY);
            g2.drawString(d.desc, dx + 16, dy + 47);
        }

        g2.setFont(new Font("SansSerif", Font.BOLD, 13));
        g2.setColor(Color.LIGHT_GRAY);
        String cPrompt = "2. SELECT YOUR VEHICLE (LEFT / RIGHT ARROWS):";
        g2.drawString(cPrompt, (WIDTH - g2.getFontMetrics().stringWidth(cPrompt)) / 2, 216);

        int cardW = 315, cardH = 265, gap = 22;
        int startX = (WIDTH - (cardW * 3 + gap * 2)) / 2;

        for (int i = 0; i < garage.length; i++) {
            CarSpec c = garage[i];
            int cx = startX + i * (cardW + gap);
            int cy = 228;
            boolean sel = (i == selectedCarIndex);

            g2.setColor(sel ? new Color(22, 34, 62, 240) : new Color(14, 18, 34, 210));
            g2.fillRoundRect(cx, cy, cardW, cardH, 16, 16);
            g2.setStroke(new BasicStroke(sel ? 3f : 1f));
            g2.setColor(sel ? new Color(0, 235, 255) : new Color(65, 80, 115));
            g2.drawRoundRect(cx, cy, cardW, cardH, 16, 16);
            g2.setStroke(new BasicStroke(1f));

            g2.setColor(c.primary);
            g2.fillRoundRect(cx + 20, cy + 16, cardW - 40, 10, 5, 5);

            g2.setFont(new Font("SansSerif", Font.BOLD, 21));
            g2.setColor(Color.WHITE);
            g2.drawString(c.name, cx + 20, cy + 54);

            g2.setFont(new Font("SansSerif", Font.BOLD, 11));
            g2.setColor(c.accent);
            g2.drawString(c.tag, cx + 20, cy + 72);

            drawStatRow(g2, "TOP SPEED", (c.maxSpeed - 125) / 45.0 * 100, cx + 20, cy + 98, new Color(0, 220, 255));
            drawStatRow(g2, "HANDLING", (c.steerSpeed - 14.0) / 13.0 * 100, cx + 20, cy + 138, new Color(90, 255, 140));
            drawStatRow(g2, "ARMOR", c.maxArmor / 145.0 * 100, cx + 20, cy + 178, new Color(255, 95, 70));

            if (sel) {
                g2.setFont(new Font("SansSerif", Font.BOLD, 11));
                g2.setColor(new Color(0, 235, 255));
                g2.drawString("★ SELECTED VEHICLE", cx + 20, cy + 236);
            }
        }

        g2.setFont(new Font("SansSerif", Font.BOLD, 14));
        g2.setColor(new Color(200, 215, 235));
        String controls = "WASD / Arrows: Steer   |   SPACE: Power Drift   |   SHIFT: Nitro   |   C: Camera   |   P: Pause";
        g2.drawString(controls, (WIDTH - g2.getFontMetrics().stringWidth(controls)) / 2, 548);

        int pulseAlpha = (int) (185 + Math.sin(animTime * 6.0) * 70);
        g2.setFont(new Font("SansSerif", Font.BOLD, 28));
        g2.setColor(new Color(80, 255, 150, pulseAlpha));
        String go = "PRESS ENTER TO RACE (" + selectedDifficulty.label + ")";
        g2.drawString(go, (WIDTH - g2.getFontMetrics().stringWidth(go)) / 2, 615);
    }

    private void drawStatRow(Graphics2D g2, String label, double pct, int x, int y, Color col) {
        g2.setFont(new Font("SansSerif", Font.BOLD, 11));
        g2.setColor(Color.LIGHT_GRAY);
        g2.drawString(label, x, y);
        g2.setColor(new Color(38, 46, 68));
        g2.fillRoundRect(x, y + 6, 275, 9, 5, 5);
        g2.setColor(col);
        g2.fillRoundRect(x, y + 6, (int) (275 * Math.max(10, Math.min(100, pct)) / 100.0), 9, 5, 5);
    }

    private void drawPauseOverlay(Graphics2D g2) {
        g2.setColor(new Color(6, 9, 20, 195));
        g2.fillRect(0, 0, WIDTH, HEIGHT);

        g2.setFont(new Font("SansSerif", Font.BOLD, 42));
        g2.setColor(new Color(0, 235, 255));
        String title = "RACE PAUSED";
        g2.drawString(title, (WIDTH - g2.getFontMetrics().stringWidth(title)) / 2, HEIGHT / 2 - 90);

        String[] options = {"RESUME RACE", "RESTART RUN", "CHANGE CAR / DIFFICULTY"};
        for (int i = 0; i < options.length; i++) {
            boolean sel = (i == pauseSelection);
            int bw = 340, bh = 48;
            int bx = (WIDTH - bw) / 2;
            int by = HEIGHT / 2 - 35 + i * 64;

            g2.setColor(sel ? new Color(26, 42, 75) : new Color(16, 22, 40));
            g2.fillRoundRect(bx, by, bw, bh, 12, 12);
            g2.setColor(sel ? new Color(0, 235, 255) : new Color(65, 80, 110));
            g2.drawRoundRect(bx, by, bw, bh, 12, 12);

            g2.setFont(new Font("SansSerif", Font.BOLD, 18));
            g2.setColor(sel ? Color.WHITE : Color.LIGHT_GRAY);
            g2.drawString(options[i], bx + (bw - g2.getFontMetrics().stringWidth(options[i])) / 2, by + 31);
        }
    }

    private void drawGameOverOverlay(Graphics2D g2) {
        g2.setColor(new Color(6, 8, 18, 205));
        g2.fillRect(0, 0, WIDTH, HEIGHT);

        g2.setFont(new Font("SansSerif", Font.BOLD, 44));
        g2.setColor(new Color(255, 65, 90));
        g2.drawString(gameOverReason, (WIDTH - g2.getFontMetrics().stringWidth(gameOverReason)) / 2, HEIGHT / 2 - 65);

        g2.setFont(new Font("SansSerif", Font.BOLD, 20));
        g2.setColor(selectedDifficulty.color);
        String dStr = "DIFFICULTY: " + selectedDifficulty.label + "   |   CAR: " + garage[selectedCarIndex].name;
        g2.drawString(dStr, (WIDTH - g2.getFontMetrics().stringWidth(dStr)) / 2, HEIGHT / 2 - 15);

        g2.setFont(new Font("SansSerif", Font.BOLD, 24));
        g2.setColor(Color.WHITE);
        String s1 = "FINAL SCORE: " + String.format("%,d", score) + "    |    HIGH SCORE: " + String.format("%,d", highScore);
        g2.drawString(s1, (WIDTH - g2.getFontMetrics().stringWidth(s1)) / 2, HEIGHT / 2 + 30);

        g2.setFont(new Font("SansSerif", Font.BOLD, 22));
        g2.setColor(new Color(0, 235, 255));
        String s2 = "Press R to Retry   |   Press ESC for Garage & Difficulty";
        g2.drawString(s2, (WIDTH - g2.getFontMetrics().stringWidth(s2)) / 2, HEIGHT / 2 + 88);
    }

    // =========================================================================
    // KEYBOARD CONTROLS
    // =========================================================================
    @Override
    public void keyPressed(KeyEvent e) {
        int code = e.getKeyCode();
        if (code >= 0 && code < keys.length) keys[code] = true;

        if (state == State.MENU) {
            Difficulty[] diffs = Difficulty.values();
            if (code == KeyEvent.VK_UP || code == KeyEvent.VK_W) {
                selectedDifficulty = diffs[(selectedDifficulty.ordinal() + diffs.length - 1) % diffs.length];
                soundEngine.triggerTone(740.0, 2000);
            } else if (code == KeyEvent.VK_DOWN || code == KeyEvent.VK_S) {
                selectedDifficulty = diffs[(selectedDifficulty.ordinal() + 1) % diffs.length];
                soundEngine.triggerTone(740.0, 2000);
            } else if (code == KeyEvent.VK_LEFT || code == KeyEvent.VK_A) {
                selectedCarIndex = (selectedCarIndex + garage.length - 1) % garage.length;
                soundEngine.triggerTone(620.0, 2000);
            } else if (code == KeyEvent.VK_RIGHT || code == KeyEvent.VK_D) {
                selectedCarIndex = (selectedCarIndex + 1) % garage.length;
                soundEngine.triggerTone(620.0, 2000);
            } else if (code == KeyEvent.VK_ENTER) {
                startNewRun();
            }
        } else if (state == State.PLAYING || state == State.COUNTDOWN) {
            if (code == KeyEvent.VK_C) hoodCamera = !hoodCamera;
            else if (code == KeyEvent.VK_P || code == KeyEvent.VK_ESCAPE) {
                pauseSelection = 0;
                state = State.PAUSED;
            }
        } else if (state == State.PAUSED) {
            if (code == KeyEvent.VK_UP || code == KeyEvent.VK_W) {
                pauseSelection = (pauseSelection + 2) % 3;
                soundEngine.triggerTone(680.0, 1800);
            } else if (code == KeyEvent.VK_DOWN || code == KeyEvent.VK_S) {
                pauseSelection = (pauseSelection + 1) % 3;
                soundEngine.triggerTone(680.0, 1800);
            } else if (code == KeyEvent.VK_ENTER) {
                if (pauseSelection == 0) state = State.PLAYING;
                else if (pauseSelection == 1) startNewRun();
                else state = State.MENU;
            } else if (code == KeyEvent.VK_P || code == KeyEvent.VK_ESCAPE) {
                state = State.PLAYING;
            }
        } else if (state == State.GAME_OVER) {
            if (code == KeyEvent.VK_R || code == KeyEvent.VK_ENTER) startNewRun();
            else if (code == KeyEvent.VK_ESCAPE) state = State.MENU;
        }

        if (code == KeyEvent.VK_M) soundEngine.toggleMute();
    }

    @Override
    public void keyReleased(KeyEvent e) {
        int code = e.getKeyCode();
        if (code >= 0 && code < keys.length) keys[code] = false;
    }

    @Override
    public void keyTyped(KeyEvent e) {}

    // =========================================================================
    // ROAD-RELATIVE 3D ENTITY CLASSES
    // =========================================================================
    private class TrafficVehicle {
        double z, speed, laneOffset, targetLaneOffset, laneYaw, width, height, length;
        Color primary, accent;
        boolean isPolice, oncoming, nearMissed = false;
        double laneSwitchTimer;

        TrafficVehicle(double z, double speed, int type, double laneOffset, boolean oncoming) {
            this.z = z;
            this.speed = speed;
            this.laneOffset = laneOffset;
            this.targetLaneOffset = laneOffset;
            this.oncoming = oncoming;
            this.laneSwitchTimer = 1.4 + rng.nextDouble() * 2.5;
            this.isPolice = (type == 3);

            if (type == 2) {
                width = 2.75; height = 2.75; length = 8.4;
                primary = new Color(210, 215, 225);
                accent = new Color(55, 95, 165);
            } else if (type == 1) {
                width = 2.1; height = 1.18; length = 4.2;
                primary = oncoming ? new Color(255, 45, 95) : new Color(240, 185, 35);
                accent = new Color(35, 35, 45);
            } else if (isPolice) {
                width = 2.2; height = 1.32; length = 4.5;
                primary = new Color(22, 25, 36);
                accent = Color.WHITE;
            } else {
                width = 2.15; height = 1.38; length = 4.4;
                Color[] cols = {new Color(65, 135, 225), new Color(155, 75, 215), new Color(55, 185, 135), new Color(220, 95, 65)};
                primary = cols[rng.nextInt(cols.length)];
                accent = primary.darker();
            }
        }

        double getWorldX() {
            return getRoadCenterX(z) + laneOffset;
        }

        void update(double dt, double playerRoadOffset, double pZ, int heat, Difficulty diff) {
            if (isPolice && z > pZ + 6) {
                double aggro = (diff == Difficulty.HARD) ? 2.2 : (diff == Difficulty.MEDIUM ? 1.6 : 1.2);
                targetLaneOffset += (playerRoadOffset - targetLaneOffset) * dt * aggro;
                speed = Math.max(speed, 66 + heat * 4.5);
            } else if (!oncoming) {
                laneSwitchTimer -= dt;
                if (laneSwitchTimer <= 0) {
                    laneSwitchTimer = (diff == Difficulty.HARD ? 1.8 : 2.8) + rng.nextDouble() * 2.4;
                    int minLane = (diff == Difficulty.EASY) ? 0 : 1;
                    int lane = minLane + rng.nextInt(4 - minLane);
                    targetLaneOffset = -9.6 + lane * 6.4;
                }
            }

            z += speed * dt;
            double dLane = targetLaneOffset - laneOffset;
            laneOffset += dLane * Math.min(1.0, dt * 4.2);
            laneYaw = Math.atan2(dLane * 0.22, Math.max(12, Math.abs(speed)));
        }
    }

    private class RoadBarrier {
        double z, laneOffset, width;
        boolean hit = false;
        RoadBarrier(double z, double laneOffset, double width) { this.z = z; this.laneOffset = laneOffset; this.width = width; }
        double getWorldX() { return getRoadCenterX(z) + laneOffset; }
    }

    private class BoostGate {
        double z, laneOffset;
        boolean collected = false;
        BoostGate(double z, double laneOffset) { this.z = z; this.laneOffset = laneOffset; }
        double getWorldX() { return getRoadCenterX(z) + laneOffset; }
    }

    private static class SparkParticle {
        double x, y, z, vx, vy, vz, life;
        Color color;

        SparkParticle(double x, double y, double z, double vx, double vy, double vz, Color color, double life) {
            this.x = x; this.y = y; this.z = z;
            this.vx = vx; this.vy = vy; this.vz = vz;
            this.color = color; this.life = life;
        }

        void update(double dt) {
            x += vx * dt;
            y += vy * dt;
            z += vz * dt;
            vy -= 22.0 * dt;
            life -= dt;
        }
    }

    // =========================================================================
    // PROCEDURAL REAL-TIME AUDIO SYNTHESIZER
    // =========================================================================
    private static class SoundEngine extends Thread {
        private volatile double speedRatio = 0;
        private volatile boolean drifting = false;
        private volatile boolean boosting = false;
        private volatile boolean muted = false;
        private volatile int toneTicks = 0;
        private volatile double toneFreq = 880.0;
        private volatile int crashTicks = 0;

        SoundEngine() { setDaemon(true); }

        void update(double speedRatio, boolean drifting, boolean boosting) {
            this.speedRatio = Math.max(0, Math.min(1.4, speedRatio));
            this.drifting = drifting;
            this.boosting = boosting;
        }

        void triggerTone(double freq, int ticks) {
            this.toneFreq = freq;
            this.toneTicks = ticks;
        }

        void triggerCrash() { crashTicks = 6000; }
        void triggerScrape() { crashTicks = Math.max(crashTicks, 1800); }
        void toggleMute() { muted = !muted; }

        @Override
        public void run() {
            try {
                float sampleRate = 22050f;
                AudioFormat format = new AudioFormat(sampleRate, 8, 1, true, false);
                SourceDataLine line = AudioSystem.getSourceDataLine(format);
                line.open(format, 2048);
                line.start();

                byte[] buf = new byte[512];
                double phase = 0;
                double tonePhase = 0;
                Random r = new Random();

                while (true) {
                    if (muted) {
                        Arrays.fill(buf, (byte) 0);
                        line.write(buf, 0, buf.length);
                        continue;
                    }

                    double freq = 42.0 + speedRatio * 140.0 + (boosting ? 48.0 : 0.0);
                    for (int i = 0; i < buf.length; i++) {
                        phase += (2.0 * Math.PI * freq) / sampleRate;
                        double engine = (Math.sin(phase) * 0.6 + Math.sin(phase * 2.0) * 0.3) * (speedRatio > 0.02 ? 18 : 0);

                        double sfx = 0;
                        if (drifting) sfx += (r.nextDouble() - 0.5) * 24.0;
                        if (boosting) sfx += (r.nextDouble() - 0.5) * 16.0;
                        if (crashTicks > 0) {
                            sfx += (r.nextDouble() - 0.5) * 65.0 * (crashTicks / 6000.0);
                            crashTicks--;
                        }
                        if (toneTicks > 0) {
                            tonePhase += (2.0 * Math.PI * toneFreq) / sampleRate;
                            sfx += Math.sin(tonePhase) * 28.0 * Math.min(1.0, toneTicks / 2500.0);
                            toneTicks--;
                        }

                        int sample = (int) Math.max(-127, Math.min(127, engine + sfx));
                        buf[i] = (byte) sample;
                    }
                    line.write(buf, 0, buf.length);
                }
            } catch (Exception ignored) {
            }
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("Apex Horizon 3D");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setResizable(false);
            frame.add(new ApexHorizon3D());
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        });
    }
}