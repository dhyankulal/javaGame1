import javax.sound.sampled.*;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Arc2D;
import java.util.*;
import java.util.List;

class Game2 extends JPanel implements ActionListener, KeyListener, MouseListener {

    // Window & 3D Projection Constants
    private static final int WIDTH = 1160;
    private static final int HEIGHT = 740;
    private static final double NEAR_PLANE = 1.5;
    private static final double FAR_PLANE = 450.0;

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

    // Difficulty Tiers
    private enum Difficulty {
        EASY("EASY", "SWEEPING HILLS • HURDLES • 3 LIFELINES", 30.0, 17.0, 1.00, 0.00, 0.35, 36.0, new Color(65, 225, 135)),
        MEDIUM("MEDIUM", "STEEP HILLS • ONCOMING TRAFFIC • SPIKE STRIPS", 25.0, 14.0, 1.28, 0.25, 0.55, 29.0, new Color(255, 190, 45)),
        HARD("HARD", "EXTREME CURVES & HILLS • HEAVY HURDLES", 21.0, 12.0, 1.55, 0.42, 0.75, 23.0, new Color(255, 55, 85));

        final String label, desc;
        final double startTime, checkpointBonus, terrainMult, oncomingChance, hurdleChance, spawnGap;
        final Color color;

        Difficulty(String label, String desc, double startTime, double checkpointBonus,
                   double terrainMult, double oncomingChance, double hurdleChance, double spawnGap, Color color) {
            this.label = label;
            this.desc = desc;
            this.startTime = startTime;
            this.checkpointBonus = checkpointBonus;
            this.terrainMult = terrainMult;
            this.oncomingChance = oncomingChance;
            this.hurdleChance = hurdleChance;
            this.spawnGap = spawnGap;
            this.color = color;
        }
    }

    private Difficulty selectedDifficulty = Difficulty.EASY;

    // Distinct Modern Vehicle Archetypes
    private enum BodyStyle { HYPERCAR, EV_COUPE, ROADSTER, ARMORED_SUV }

    private static class CarSpec {
        final String name, tag, perk;
        final BodyStyle style;
        final double maxSpeed, accel, steerSpeed, maxArmor;
        final Color primary, secondary, accent;

        CarSpec(String name, String tag, String perk, BodyStyle style,
                double maxSpeed, double accel, double steerSpeed, double maxArmor,
                Color primary, Color secondary, Color accent) {
            this.name = name;
            this.tag = tag;
            this.perk = perk;
            this.style = style;
            this.maxSpeed = maxSpeed;
            this.accel = accel;
            this.steerSpeed = steerSpeed;
            this.maxArmor = maxArmor;
            this.primary = primary;
            this.secondary = secondary;
            this.accent = accent;
        }
    }

    private final CarSpec[] garage = {
        new CarSpec("APEX GT-R", "TWIN-TURBO HYPERCAR", "HIGHEST TOP SPEED", BodyStyle.HYPERCAR,
            168, 58, 22.5, 100, new Color(225, 28, 52), new Color(28, 32, 42), new Color(255, 210, 75)),
        new CarSpec("SPECTRE EV", "CYBER FASTBACK COUPE", "INSTANT ACCELERATION", BodyStyle.EV_COUPE,
            162, 68, 24.0, 95, new Color(235, 240, 248), new Color(24, 30, 44), new Color(0, 235, 255)),
        new CarSpec("VIPER RS", "TRACK DRIFT ROADSTER", "RAZOR STEERING & DRIFT", BodyStyle.ROADSTER,
            158, 61, 26.5, 90, new Color(18, 155, 235), new Color(20, 26, 38), new Color(255, 70, 150)),
        new CarSpec("TITAN RAPTOR", "ARMORED V8 SUV", "SMASH HURDLES IN NITRO", BodyStyle.ARMORED_SUV,
            152, 54, 20.0, 150, new Color(235, 130, 20), new Color(32, 36, 44), new Color(255, 235, 180))
    };
    private int selectedCarIndex = 0;
    private int pauseSelection = 0;

    // UI Hitboxes for Mouse Selection
    private final Rectangle[] diffCardBounds = new Rectangle[3];
    private final Rectangle[] carCardBounds = new Rectangle[4];
    private Rectangle raceButtonBounds = new Rectangle();

    // Road-Locked Player Physics
    private double roadOffset = 3.2;
    private double lateralSpeed = 0;
    private double playerZ = 0;
    private double speed = 0;
    private double carVisualYaw = 0;
    private double carRoll = 0;
    private double carPitch = 0;
    private double animTime = 0;
    private double countdownTimer = 3.2;
    private double recoveryShield = 0;
    private double oilSlipTimer = 0;
    private int lastBeep = 4;
    private boolean drifting = false;
    private boolean boosting = false;
    private boolean hoodCamera = false;

    // Gameplay & Lifeline State
    private static final int MAX_LIFELINES = 3;
    private int lifelines = MAX_LIFELINES;
    private double armor = 100;
    private double nitro = 100;
    private double checkpointTime = 30.0;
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
    private final List<RoadHurdle> hurdles = new ArrayList<>();
    private final List<BoostGate> gates = new ArrayList<>();
    private final List<LifelinePickup> pickups = new ArrayList<>();
    private final List<SparkParticle> sparks = new ArrayList<>();
    private double nextTrafficZ = 180;
    private double nextHurdleZ = 240;
    private double nextGateZ = 310;
    private double nextPickupZ = 420;

    private SoundEngine soundEngine;

    public Game2() {
        setPreferredSize(new Dimension(WIDTH, HEIGHT));
        setBackground(new Color(18, 22, 38));
        setFocusable(true);
        addKeyListener(this);
        addMouseListener(this);

        soundEngine = new SoundEngine();
        soundEngine.start();

        timer = new javax.swing.Timer(16, this);
        timer.start();
    }

    private void startNewRun() {
        CarSpec spec = garage[selectedCarIndex];
        playerZ = 0;
        roadOffset = 3.2;
        lateralSpeed = 0;
        speed = 0;
        carVisualYaw = 0;
        carRoll = 0;
        carPitch = 0;
        lifelines = MAX_LIFELINES;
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
        oilSlipTimer = 0;

        traffic.clear();
        hurdles.clear();
        gates.clear();
        pickups.clear();
        sparks.clear();

        nextTrafficZ = 180;
        nextHurdleZ = 240;
        nextGateZ = 310;
        nextPickupZ = 420;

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
            triggerBanner(revving ? "TURBO LAUNCH! GO!" : "GO! CONQUER THE HILLS!", new Color(75, 255, 145));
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

        if (recoveryShield > 0) recoveryShield = Math.max(0, recoveryShield - dt);
        if (oilSlipTimer > 0) oilSlipTimer = Math.max(0, oilSlipTimer - dt);

        // Timer & Lifeline Trigger on Timeout
        checkpointTime -= dt;
        if (checkpointTime <= 0) {
            if (useLifeline("TIME OUT! LIFELINE SAVED YOU! (+15s)")) {
                checkpointTime = 15.0;
            } else {
                checkpointTime = 0;
                triggerGameOver("TIME EXPIRED! NO LIFELINES LEFT!");
                return;
            }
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

        // Hill Grade Physics (Subtle uphill drag, downhill speed boost!)
        double grade = getRoadGrade(playerZ); // positive = uphill, negative = downhill
        double hillEffect = -grade * 26.0;

        double targetMax = spec.maxSpeed * (boosting ? 1.32 : 1.0) + (grade < -0.05 ? 10.0 : 0.0);
        if (up) {
            double recoveryBoost = (speed < 70.0) ? 1.35 : 1.0;
            speed += (spec.accel * recoveryBoost * (boosting ? 1.85 : 1.0) + hillEffect) * dt;
            carPitch += (-0.032 - carPitch) * 0.14;
        } else if (down) {
            speed -= 95.0 * dt;
            carPitch += (0.048 - carPitch) * 0.16;
        } else {
            speed += (-14.0 + hillEffect) * dt;
            carPitch *= 0.88;
        }
        speed = Math.max(0, Math.min(targetMax, speed));
        playerZ += speed * dt;

        // Precision Arcade Steering (With temporary oil-slick wobble if hit)
        double steerInput = (right ? 1.0 : 0.0) - (left ? 1.0 : 0.0);
        if (oilSlipTimer > 0) {
            steerInput += Math.sin(animTime * 22.0) * 0.65;
        }
        drifting = handbrake && Math.abs(steerInput) > 0.1 && speed > 65;

        double steerMult = drifting ? 1.38 : 1.0;
        double targetLatSpeed = steerInput * spec.steerSpeed * steerMult;

        if (Math.abs(steerInput) > 0.05) {
            double response = (oilSlipTimer > 0) ? 0.08 : (drifting ? 0.16 : 0.34);
            lateralSpeed += (targetLatSpeed - lateralSpeed) * response;
        } else {
            lateralSpeed *= (oilSlipTimer > 0) ? 0.92 : (drifting ? 0.82 : 0.52);
            if (Math.abs(lateralSpeed) < 0.15) lateralSpeed = 0;
        }

        roadOffset += lateralSpeed * dt;

        if (drifting) {
            speed -= 8.0 * dt;
            nitro = Math.min(100, nitro + 10.0 * dt);
            score += (int) (speed * 0.16 * combo);
            spawnDriftSparks();
        }

        double roadSlope = getRoadSlope(playerZ);
        double targetVisualYaw = roadSlope + (lateralSpeed / 48.0) + (drifting ? steerInput * 0.22 : 0);
        carVisualYaw += (targetVisualYaw - carVisualYaw) * 0.22;
        carRoll += (-steerInput * 0.085 - carRoll) * 0.18;

        // Guardrail Boundary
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
                if (!useLifeline("GUARDRAIL CRASH! LIFELINE ACTIVATED!")) {
                    armor = 0;
                    triggerGameOver("GUARDRAIL IMPACT DESTROYED CAR!");
                    return;
                }
            }
        }

        // Checkpoint Reached
        if (playerZ >= nextCheckpointZ) {
            double bonus = Math.max(10.0, selectedDifficulty.checkpointBonus - heatLevel * 0.75);
            checkpointTime = Math.min(45.0, checkpointTime + bonus);
            lastCheckpointZ = nextCheckpointZ;
            nextCheckpointZ += 1450.0 + heatLevel * 150.0;
            int bonusPts = (int) (1200 * combo * selectedDifficulty.terrainMult);
            score += bonusPts;
            flashColor = new Color(60, 255, 140);
            flashAlpha = 0.22;
            triggerBanner("CHECKPOINT! +" + (int) bonus + "s TIME  (+" + bonusPts + ")", new Color(70, 255, 150));
            soundEngine.triggerTone(880.0, 3500);
        }

        score += (int) (speed * dt * 14 * combo * selectedDifficulty.terrainMult);
        if (combo > 1) {
            comboTimer -= dt;
            if (comboTimer <= 0) combo = 1;
        }

        // Spawn Entities Ahead
        while (nextTrafficZ < playerZ + FAR_PLANE) spawnTrafficAhead();
        while (nextHurdleZ < playerZ + FAR_PLANE) spawnHurdleAhead();
        while (nextGateZ < playerZ + FAR_PLANE) spawnGateAhead();
        while (nextPickupZ < playerZ + FAR_PLANE) spawnPickupAhead();

        double playerWorldX = getRoadCenterX(playerZ) + roadOffset;
        boolean isArmoredSUV = (spec.style == BodyStyle.ARMORED_SUV);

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
                if (isArmoredSUV && boosting) {
                    it.remove();
                    score += 600 * combo;
                    shakeIntensity = 11;
                    spawnCrashSparks(v.getWorldX(), v.z);
                    soundEngine.triggerCrash();
                    triggerBanner("RAPTOR SMASH! +600", Color.ORANGE);
                } else if (recoveryShield <= 0) {
                    it.remove();
                    double impactMult = v.oncoming ? 1.45 : 1.0;
                    speed = Math.max(52.0, speed * 0.62);
                    lateralSpeed = 0;
                    armor -= (v.isPolice ? 24 : 28) * impactMult;
                    combo = 1;
                    recoveryShield = 1.5;
                    shakeIntensity = 14;
                    flashColor = new Color(255, 35, 35);
                    flashAlpha = 0.42;
                    spawnCrashSparks(playerWorldX, playerZ + 2);
                    soundEngine.triggerCrash();

                    if (armor <= 0) {
                        if (!useLifeline("WRECKED! LIFELINE REVIVED YOUR CAR!")) {
                            armor = 0;
                            triggerGameOver(v.oncoming ? "HEAD-ON COLLISION!" : (v.isPolice ? "BUSTED BY INTERCEPTOR!" : "VEHICLE WRECKED!"));
                            return;
                        }
                    } else {
                        triggerBanner("IMPACT! 1.5s RECOVERY SHIELD", new Color(255, 195, 60));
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

        // Update Highway Hurdles (Roadblocks, Spike Strips, Oil Slicks)
        Iterator<RoadHurdle> hIt = hurdles.iterator();
        while (hIt.hasNext()) {
            RoadHurdle h = hIt.next();
            if (h.z < playerZ - 25) {
                hIt.remove();
                continue;
            }
            if (!h.hit && Math.abs(h.z - playerZ) < 2.6 && Math.abs(h.laneOffset - roadOffset) < (h.width * 0.5 + 1.0)) {
                h.hit = true;
                if (isArmoredSUV && boosting) {
                    score += 350 * combo;
                    shakeIntensity = 9;
                    spawnCrashSparks(h.getWorldX(), h.z);
                    soundEngine.triggerCrash();
                    triggerBanner("HURDLE SMASHED! +350", Color.ORANGE);
                } else if (recoveryShield <= 0) {
                    if (h.type == HurdleType.OIL_SLICK) {
                        oilSlipTimer = 1.25;
                        lateralSpeed += (rng.nextBoolean() ? 10.5 : -10.5);
                        shakeIntensity = 6;
                        flashColor = new Color(180, 120, 255);
                        flashAlpha = 0.25;
                        soundEngine.triggerScrape();
                        triggerBanner("OIL SLICK! STEERING SLIPPERY!", new Color(210, 140, 255));
                    } else if (h.type == HurdleType.SPIKE_STRIP) {
                        speed = Math.max(48.0, speed * 0.55);
                        armor -= 18;
                        combo = 1;
                        recoveryShield = 1.2;
                        shakeIntensity = 11;
                        flashColor = new Color(255, 180, 30);
                        flashAlpha = 0.35;
                        spawnCrashSparks(h.getWorldX(), h.z);
                        soundEngine.triggerCrash();
                        if (armor <= 0 && !useLifeline("SPIKE STRIP! LIFELINE SAVED YOU!")) {
                            armor = 0;
                            triggerGameOver("TIRES SHREDDED BY SPIKE STRIP!");
                            return;
                        }
                        triggerBanner("SPIKE STRIP! SPEED & ARMOR LOST!", new Color(255, 200, 60));
                    } else {
                        // Construction Barrier
                        speed = Math.max(52.0, speed * 0.62);
                        lateralSpeed = 0;
                        armor -= (selectedDifficulty == Difficulty.HARD ? 32 : 24);
                        combo = 1;
                        recoveryShield = 1.5;
                        shakeIntensity = 13;
                        flashColor = new Color(255, 110, 20);
                        flashAlpha = 0.38;
                        spawnCrashSparks(h.getWorldX(), h.z);
                        soundEngine.triggerCrash();
                        if (armor <= 0) {
                            if (!useLifeline("ROADBLOCK HIT! LIFELINE SAVED YOU!")) {
                                armor = 0;
                                triggerGameOver("SMASHED INTO ROADBLOCK!");
                                return;
                            }
                        } else {
                            triggerBanner("BARRIER HIT! 1.5s RECOVERY SHIELD", new Color(255, 195, 60));
                        }
                    }
                }
            }
        }

        // Update Turbo Boost Gates
        Iterator<BoostGate> gIt = gates.iterator();
        while (gIt.hasNext()) {
            BoostGate gate = gIt.next();
            if (gate.z < playerZ - 25) {
                gIt.remove();
                continue;
            }
            if (!gate.collected && Math.abs(gate.z - playerZ) < 3.6 && Math.abs(gate.laneOffset - roadOffset) < 3.4) {
                gate.collected = true;
                nitro = Math.min(100, nitro + 42);
                armor = Math.min(spec.maxArmor, armor + 12);
                score += 300 * combo;
                flashColor = new Color(0, 220, 255);
                flashAlpha = 0.20;
                triggerBanner("TURBO GATE! +NITRO & +ARMOR", new Color(80, 255, 220));
                soundEngine.triggerTone(1040.0, 3000);
            }
        }

        // Update Collectible Lifeline / Repair Pickups
        Iterator<LifelinePickup> pIt = pickups.iterator();
        while (pIt.hasNext()) {
            LifelinePickup lp = pIt.next();
            if (lp.z < playerZ - 25) {
                pIt.remove();
                continue;
            }
            if (!lp.collected && Math.abs(lp.z - playerZ) < 3.4 && Math.abs(lp.laneOffset - roadOffset) < 3.0) {
                lp.collected = true;
                armor = Math.min(spec.maxArmor, armor + 45);
                if (lifelines < MAX_LIFELINES) {
                    lifelines++;
                    triggerBanner("LIFELINE RESTORED! (" + lifelines + "/" + MAX_LIFELINES + " HEARTS) +ARMOR", new Color(80, 255, 140));
                } else {
                    checkpointTime = Math.min(45.0, checkpointTime + 5.0);
                    score += 500 * combo;
                    triggerBanner("FULL LIFELINES! +45 ARMOR & +5s TIME!", new Color(80, 255, 140));
                }
                flashColor = new Color(60, 255, 120);
                flashAlpha = 0.26;
                soundEngine.triggerTone(1180.0, 3500);
            }
        }

        sparks.forEach(s -> s.update(dt));
        sparks.removeIf(s -> s.life <= 0);

        if (shakeIntensity > 0) shakeIntensity *= 0.85;
        if (flashAlpha > 0) flashAlpha = Math.max(0, flashAlpha - dt * 1.45);
        if (bannerTimer > 0) bannerTimer -= dt;

        soundEngine.update(speed / spec.maxSpeed, drifting, boosting);
    }

    // Consumes 1 Lifeline Heart to save the player from destruction or timeout!
    private boolean useLifeline(String message) {
        if (lifelines <= 0) return false;
        lifelines--;
        CarSpec spec = garage[selectedCarIndex];
        armor = spec.maxArmor;
        nitro = Math.max(nitro, 60.0);
        speed = Math.max(speed, 75.0);
        lateralSpeed = 0;
        oilSlipTimer = 0;
        recoveryShield = 2.5;
        flashColor = new Color(75, 255, 145);
        flashAlpha = 0.48;
        triggerBanner(message + " (" + lifelines + " LEFT)", new Color(80, 255, 150));
        soundEngine.triggerTone(1100.0, 4800);
        return true;
    }

    private void spawnTrafficAhead() {
        double gap = Math.max(20.0, selectedDifficulty.spawnGap - heatLevel * 2.2) + rng.nextDouble() * 18.0;
        nextTrafficZ += gap;

        int lane = rng.nextInt(4);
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

    private void spawnHurdleAhead() {
        double spacing = (selectedDifficulty == Difficulty.HARD ? 95 : (selectedDifficulty == Difficulty.MEDIUM ? 130 : 170));
        nextHurdleZ += spacing + rng.nextDouble() * 75;
        if (rng.nextDouble() > selectedDifficulty.hurdleChance) return;

        int lane = rng.nextInt(4);
        double laneOffset = -9.6 + lane * 6.4;
        HurdleType[] types = HurdleType.values();
        HurdleType t = types[rng.nextInt(types.length)];
        hurdles.add(new RoadHurdle(nextHurdleZ, laneOffset, t == HurdleType.SPIKE_STRIP ? 5.2 : 4.3, t));
    }

    private void spawnGateAhead() {
        nextGateZ += 265 + rng.nextDouble() * 130;
        double offset = (rng.nextInt(3) - 1) * 6.4;
        gates.add(new BoostGate(nextGateZ, offset));
    }

    private void spawnPickupAhead() {
        nextPickupZ += 390 + rng.nextDouble() * 180;
        int lane = rng.nextInt(4);
        double laneOffset = -9.6 + lane * 6.4;
        pickups.add(new LifelinePickup(nextPickupZ, laneOffset));
    }

    private void triggerBanner(String text, Color col) {
        bannerText = text;
        bannerColor = col;
        bannerTimer = 2.0;
    }

    private void triggerGameOver(String reason) {
        state = State.GAME_OVER;
        gameOverReason = reason;
        if (score > highScore) highScore = score;
        soundEngine.update(0, false, false);
    }

    // Sweeping Multi-Wave Curves & Dramatic Rolling Hills
    private double getRoadCenterX(double z) {
        double mult = (state == State.MENU) ? 0.9 : selectedDifficulty.terrainMult;
        return (Math.sin(z * 0.0042) * 54.0 + Math.cos(z * 0.0019) * 36.0) * mult;
    }

    private double getRoadSlope(double z) {
        return (getRoadCenterX(z + 6.0) - getRoadCenterX(z - 6.0)) / 12.0;
    }

    private double getRoadHeightY(double z) {
        double mult = (state == State.MENU) ? 0.9 : (0.95 + selectedDifficulty.terrainMult * 0.32);
        return (Math.sin(z * 0.0065) * 12.5 + Math.cos(z * 0.0028) * 8.5) * mult;
    }

    private double getRoadGrade(double z) {
        return (getRoadHeightY(z + 6.0) - getRoadHeightY(z - 6.0)) / 12.0;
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
    // TRUE 3D SOFTWARE RENDERER & SCULPTED VEHICLE MODELS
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

        double camYaw = Math.atan(roadSlope) * 0.72;
        double camX = hoodCamera ? playerWorldX : playerWorldX - Math.sin(camYaw) * 10.5;
        double camY = hoodCamera ? playerY + 1.55 : playerY + 4.45 + countdownPull * 0.45;
        double camZ = hoodCamera ? playerZ + 0.8 : playerZ - 10.5 - countdownPull;

        double lookAheadZ = playerZ + 38.0;
        double lookTargetY = getRoadHeightY(lookAheadZ) + (hoodCamera ? 1.1 : 1.4);
        double camPitch = Math.atan2(lookTargetY - camY, lookAheadZ - camZ) + carPitch * 0.35;
        double camRoll = carRoll * 0.65;
        double fovScale = (WIDTH * 0.68) * (boosting ? 0.88 : 1.0);

        Color fogColor = (selectedDifficulty == Difficulty.HARD) ? new Color(95, 32, 58) : new Color(75, 42, 92);
        drawBackdrop(g2, camPitch, camYaw, fogColor);

        List<RenderPoly> polyBuffer = new ArrayList<>(2400);

        // 1. Render 3D Highway Segments with Hills & Curves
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

            Color groundCol = alt ? new Color(24, 52, 48) : new Color(30, 62, 56);
            addQuad3D(polyBuffer,
                new Vec3(x1 - 190, y1 - 0.15, z1), new Vec3(x1 + 190, y1 - 0.15, z1),
                new Vec3(x2 + 190, y2 - 0.15, z2), new Vec3(x2 - 190, y2 - 0.15, z2),
                groundCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            Color curbCol = alt ? new Color(225, 45, 65) : new Color(242, 245, 250);
            addQuad3D(polyBuffer,
                new Vec3(x1 - SHOULDER_WIDTH, y1, z1), new Vec3(x1 + SHOULDER_WIDTH, y1, z1),
                new Vec3(x2 + SHOULDER_WIDTH, y2, z2), new Vec3(x2 - SHOULDER_WIDTH, y2, z2),
                curbCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            Color roadCol = alt ? new Color(36, 40, 50) : new Color(43, 48, 60);
            addQuad3D(polyBuffer,
                new Vec3(x1 - ROAD_HALF_WIDTH, y1 + 0.02, z1), new Vec3(x1 + ROAD_HALF_WIDTH, y1 + 0.02, z1),
                new Vec3(x2 + ROAD_HALF_WIDTH, y2 + 0.02, z2), new Vec3(x2 - ROAD_HALF_WIDTH, y2 + 0.02, z2),
                roadCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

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

            Color centerCol = (selectedDifficulty != Difficulty.EASY) ? new Color(255, 95, 50) : new Color(255, 205, 55);
            addQuad3D(polyBuffer,
                new Vec3(x1 - 0.26, y1 + 0.05, z1), new Vec3(x1 + 0.26, y1 + 0.05, z1),
                new Vec3(x2 + 0.26, y2 + 0.05, z2), new Vec3(x2 - 0.26, y2 + 0.05, z2),
                centerCol, false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            if (alt) {
                for (double laneX : new double[]{-6.4, 6.4}) {
                    addQuad3D(polyBuffer,
                        new Vec3(x1 + laneX - 0.18, y1 + 0.05, z1), new Vec3(x1 + laneX + 0.18, y1 + 0.05, z1),
                        new Vec3(x2 + laneX + 0.18, y2 + 0.05, z2), new Vec3(x2 + laneX - 0.18, y2 + 0.05, z2),
                        new Color(235, 240, 250), false, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                }
            }

            Color railCol = alt ? new Color(155, 168, 185) : new Color(115, 128, 145);
            addQuad3D(polyBuffer,
                new Vec3(x1 - ROAD_HALF_WIDTH - 0.4, y1, z1), new Vec3(x1 - ROAD_HALF_WIDTH - 0.4, y1 + 1.1, z1),
                new Vec3(x2 - ROAD_HALF_WIDTH - 0.4, y2 + 1.1, z2), new Vec3(x2 - ROAD_HALF_WIDTH - 0.4, y2, z2),
                railCol, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            addQuad3D(polyBuffer,
                new Vec3(x1 + ROAD_HALF_WIDTH + 0.4, y1, z1), new Vec3(x1 + ROAD_HALF_WIDTH + 0.4, y1 + 1.1, z1),
                new Vec3(x2 + ROAD_HALF_WIDTH + 0.4, y2 + 1.1, z2), new Vec3(x2 + ROAD_HALF_WIDTH + 0.4, y2, z2),
                railCol, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

            if (Math.abs(segIndex) % 4 == 0) {
                Color lampGlow = new Color(255, 225, 145);
                addBox3D(polyBuffer, x1 - ROAD_HALF_WIDTH - 1.1, y1, z1, 0.35, 7.2, 0.35, new Color(75, 85, 105), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, x1 - ROAD_HALF_WIDTH + 0.3, y1 + 7.0, z1, 2.8, 0.25, 0.45, lampGlow, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);

                addBox3D(polyBuffer, x1 + ROAD_HALF_WIDTH + 1.1, y1, z1, 0.35, 7.2, 0.35, new Color(75, 85, 105), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, x1 + ROAD_HALF_WIDTH - 0.3, y1 + 7.0, z1, 2.8, 0.25, 0.45, lampGlow, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            }

            if (Math.abs(segIndex) % 5 == 0) {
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

        // 3. Render Collectible Lifeline Pickups (Glowing Emerald Heart Cubes)
        for (LifelinePickup lp : pickups) {
            if (lp.collected || lp.z < camZ + NEAR_PLANE || lp.z > camZ + FAR_PLANE) continue;
            double lx = lp.getWorldX();
            double ly = getRoadHeightY(lp.z) + 1.1 + Math.sin(animTime * 5.0 + lp.z) * 0.35;
            addRotatedBox3D(polyBuffer, lx, ly, lp.z, 1.5, 1.5, 1.5, animTime * 2.5,
                new Color(55, 255, 130), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale, WIDTH * 0.5, HEIGHT * 0.46);
            addRotatedBox3D(polyBuffer, lx, ly + 0.35, lp.z, 2.1, 0.55, 0.55, animTime * 2.5,
                new Color(255, 230, 80), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale, WIDTH * 0.5, HEIGHT * 0.46);
        }

        // 4. Render 3D Highway Hurdles (Barriers, Spike Strips, Oil Slicks)
        for (RoadHurdle h : hurdles) {
            if (h.hit || h.z < camZ + NEAR_PLANE || h.z > camZ + FAR_PLANE) continue;
            double hx = h.getWorldX();
            double hy = getRoadHeightY(h.z);
            if (h.type == HurdleType.BARRIER) {
                addBox3D(polyBuffer, hx, hy, h.z, h.width, 1.35, 1.1, new Color(235, 95, 25), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, hx - 1.1, hy + 1.35, h.z, 0.45, 0.35, 0.45, ((int) (animTime * 6) % 2 == 0) ? Color.YELLOW : Color.RED, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, hx + 1.1, hy + 1.35, h.z, 0.45, 0.35, 0.45, ((int) (animTime * 6) % 2 == 0) ? Color.RED : Color.YELLOW, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            } else if (h.type == HurdleType.SPIKE_STRIP) {
                addBox3D(polyBuffer, hx, hy + 0.04, h.z, h.width, 0.22, 1.1, new Color(255, 210, 45), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                for (double sx = -2.0; sx <= 2.0; sx += 0.8) {
                    addBox3D(polyBuffer, hx + sx, hy + 0.24, h.z, 0.22, 0.34, 0.22, new Color(225, 235, 245), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                }
            } else {
                // Oil Slick Puddle
                addBox3D(polyBuffer, hx, hy + 0.03, h.z, h.width, 0.04, 3.6, new Color(18, 12, 32), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
                addBox3D(polyBuffer, hx + 0.4, hy + 0.05, h.z, h.width * 0.55, 0.03, 2.0, new Color(95, 45, 145), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
            }
        }

        // 5. Render Modern 3D Traffic Vehicles
        for (TrafficVehicle v : traffic) {
            if (v.z < camZ + NEAR_PLANE - 4 || v.z > camZ + FAR_PLANE) continue;
            double vx = v.getWorldX();
            double vy = getRoadHeightY(v.z);
            double vYaw = Math.atan(getRoadSlope(v.z)) + v.laneYaw;
            addModernTrafficMesh3D(polyBuffer, vx, vy, v.z, v.width, v.height, v.length, vYaw,
                v.primary, v.accent, v.isPolice, v.oncoming, v.isTruck, fogColor,
                camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
        }

        // 6. Render Sculpted Modern Player Car
        boolean showPlayerMesh = (recoveryShield <= 0) || (((int) (recoveryShield * 16)) % 2 == 0);
        if (!hoodCamera && state != State.GAME_OVER && showPlayerMesh) {
            CarSpec spec = garage[selectedCarIndex];
            double engineVib = (state == State.COUNTDOWN && (keys[KeyEvent.VK_W] || keys[KeyEvent.VK_UP])) ? 0.035 : 0.018;
            double bounce = Math.sin(animTime * (18 + speed * 0.35)) * engineVib;
            boolean braking = keys[KeyEvent.VK_S] || keys[KeyEvent.VK_DOWN];
            addSculptedPlayerCar3D(polyBuffer, playerWorldX, playerY + bounce, playerZ, carVisualYaw,
                spec, boosting, braking, recoveryShield > 0, fogColor,
                camX, camY, camZ, camYaw, camPitch, camRoll, fovScale, WIDTH * 0.5, HEIGHT * 0.46);
        }

        // 7. Render Sparks & Exhaust Flames
        for (SparkParticle s : sparks) {
            if (s.z < camZ + NEAR_PLANE) continue;
            addBox3D(polyBuffer, s.x, s.y, s.z, 0.26, 0.26, 0.26, s.color, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fovScale);
        }

        polyBuffer.sort((a, b) -> Double.compare(b.avgZ, a.avgZ));

        for (RenderPoly p : polyBuffer) {
            g2.setColor(p.color);
            g2.fillPolygon(p.xs, p.ys, p.count);
            if (p.outline) {
                g2.setColor(new Color(0, 0, 0, 50));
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

    // =========================================================================
    // SCULPTED MODERN PLAYER CAR MESH
    // =========================================================================
    private void addSculptedPlayerCar3D(List<RenderPoly> buf, double cx, double cy, double cz, double yaw,
                                        CarSpec spec, boolean isBoosting, boolean isBraking, boolean isShielded,
                                        Color fogColor, double camX, double camY, double camZ,
                                        double camYaw, double camPitch, double camRoll, double fov,
                                        double screenCenterX, double screenCenterY) {
        boolean isSUV = (spec.style == BodyStyle.ARMORED_SUV);
        double w = isSUV ? 2.42 : 2.28;
        double len = isSUV ? 4.65 : 4.55;
        double bodyH = isSUV ? 0.78 : 0.54;
        double cabinH = isSUV ? 0.58 : 0.46;

        Color bodyCol = isShielded ? new Color(110, 240, 255) : spec.primary;
        Color trimCol = spec.secondary;
        Color accentCol = isBoosting ? new Color(0, 245, 255) : spec.accent;

        addPart3D(buf, cx, cy + 0.02, cz, yaw, 0, 0, w * 1.14, 0.02, len * 1.08,
            new Color(8, 10, 16, 185), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);

        double wheelX = w * 0.47;
        double wheelZ = len * 0.31;
        double wheelRadius = isSUV ? 0.68 : 0.56;
        for (double sx : new double[]{-wheelX, wheelX}) {
            for (double sz : new double[]{-wheelZ, wheelZ}) {
                addPart3D(buf, cx, cy, cz, yaw, sx, sz, 0.36, wheelRadius, 0.82,
                    new Color(18, 20, 26), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
                double rimOut = sx > 0 ? sx + 0.04 : sx - 0.04;
                addPart3D(buf, cx, cy + wheelRadius * 0.22, cz, yaw, rimOut, sz, 0.34, wheelRadius * 0.56, 0.46,
                    new Color(205, 215, 230), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
                addPart3D(buf, cx, cy + wheelRadius * 0.72, cz, yaw, sx * 0.98, sz, 0.44, 0.22, 0.98,
                    trimCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            }
        }

        addPart3D(buf, cx, cy + 0.16, cz, yaw, 0, 0, w * 1.03, 0.14, len * 1.03,
            trimCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        addPart3D(buf, cx, cy + 0.08, cz, yaw, 0, 0, w * 0.90, 0.05, len * 0.86,
            accentCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        addPart3D(buf, cx, cy + 0.28, cz, yaw, 0, 0, w, bodyH, len * 0.98,
            bodyCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);

        for (double side : new double[]{-w * 0.505, w * 0.505}) {
            addPart3D(buf, cx, cy + 0.34, cz, yaw, side, -0.05, 0.08, bodyH * 0.65, len * 0.48,
                trimCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            addPart3D(buf, cx, cy + 0.28 + bodyH, cz, yaw, side * 1.12, len * 0.14, 0.24, 0.13, 0.22,
                bodyCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        }

        if (spec.style == BodyStyle.ROADSTER || spec.style == BodyStyle.HYPERCAR) {
            addPart3D(buf, cx, cy + 0.29 + bodyH, cz, yaw, 0, len * 0.24, w * 0.24, 0.03, len * 0.46,
                accentCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        }

        double cabZ = isSUV ? -0.18 : -0.12;
        double cabLen = isSUV ? len * 0.62 : len * 0.50;
        addTaperedCabin3D(buf, cx, cy + 0.28 + bodyH, cz, yaw, 0, cabZ,
            w * 0.86, w * 0.70, cabinH, cabLen, cabLen * 0.62,
            trimCol, new Color(18, 28, 46), bodyCol, fogColor,
            camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);

        if (spec.style == BodyStyle.HYPERCAR) {
            addPart3D(buf, cx, cy + 0.28 + bodyH, cz, yaw, -w * 0.28, -len * 0.43, 0.08, 0.34, 0.22,
                trimCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            addPart3D(buf, cx, cy + 0.28 + bodyH, cz, yaw, w * 0.28, -len * 0.43, 0.08, 0.34, 0.22,
                trimCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            addPart3D(buf, cx, cy + 0.60 + bodyH, cz, yaw, 0, -len * 0.45, w * 1.04, 0.08, 0.38,
                trimCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            addPart3D(buf, cx, cy + 0.54 + bodyH, cz, yaw, -w * 0.52, -len * 0.45, 0.06, 0.22, 0.44,
                accentCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            addPart3D(buf, cx, cy + 0.54 + bodyH, cz, yaw, w * 0.52, -len * 0.45, 0.06, 0.22, 0.44,
                accentCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        } else if (spec.style == BodyStyle.EV_COUPE) {
            addPart3D(buf, cx, cy + 0.28 + bodyH, cz, yaw, 0, -len * 0.46, w * 0.92, 0.16, 0.28,
                bodyCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        } else if (spec.style == BodyStyle.ROADSTER) {
            addPart3D(buf, cx, cy + 0.28 + bodyH, cz, yaw, -w * 0.22, -len * 0.22, 0.28, 0.26, 0.14,
                accentCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            addPart3D(buf, cx, cy + 0.28 + bodyH, cz, yaw, w * 0.22, -len * 0.22, 0.28, 0.26, 0.14,
                accentCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            addPart3D(buf, cx, cy + 0.34 + bodyH, cz, yaw, 0, -len * 0.46, w * 0.96, 0.10, 0.30,
                trimCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        } else if (spec.style == BodyStyle.ARMORED_SUV) {
            addPart3D(buf, cx, cy + 0.28 + bodyH + cabinH, cz, yaw, 0, cabZ + cabLen * 0.25, w * 0.66, 0.14, 0.18,
                new Color(220, 245, 255), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            addPart3D(buf, cx, cy + 0.42, cz, yaw, 0, -len * 0.51, 0.78, 0.72, 0.24,
                new Color(22, 24, 30), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        }

        Color tailGlow = isBraking ? new Color(255, 175, 175) : (spec.style == BodyStyle.EV_COUPE ? new Color(255, 30, 80) : new Color(255, 20, 40));
        addPart3D(buf, cx, cy + 0.26 + bodyH * 0.68, cz, yaw, 0, -len * 0.495, w * 0.92, 0.14, 0.08,
            tailGlow, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);

        addPart3D(buf, cx, cy + 0.26 + bodyH * 0.55, cz, yaw, -w * 0.34, len * 0.495, 0.48, 0.12, 0.08,
            new Color(225, 245, 255), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
        addPart3D(buf, cx, cy + 0.26 + bodyH * 0.55, cz, yaw, w * 0.34, len * 0.495, 0.48, 0.12, 0.08,
            new Color(225, 245, 255), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);

        if (spec.style != BodyStyle.EV_COUPE) {
            Color pipeCol = isBoosting ? new Color(0, 240, 255) : new Color(175, 185, 200);
            for (double ex : new double[]{-w * 0.28, -w * 0.18, w * 0.18, w * 0.28}) {
                addPart3D(buf, cx, cy + 0.22, cz, yaw, ex, -len * 0.505, 0.14, 0.12, 0.16,
                    pipeCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, screenCenterX, screenCenterY);
            }
        }
    }

    private void addModernTrafficMesh3D(List<RenderPoly> buf, double cx, double cy, double cz,
                                        double w, double h, double len, double yaw,
                                        Color primary, Color accent, boolean isPolice, boolean oncoming, boolean isTruck,
                                        Color fogColor, double camX, double camY, double camZ,
                                        double camYaw, double camPitch, double camRoll, double fov) {
        addPart3D(buf, cx, cy + 0.02, cz, yaw, 0, 0, w * 1.12, 0.02, len * 1.06,
            new Color(10, 14, 20, 175), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);

        double wx = w * 0.48, wz = len * 0.32;
        for (double sx : new double[]{-wx, wx}) {
            for (double sz : new double[]{-wz, wz}) {
                addPart3D(buf, cx, cy, cz, yaw, sx, sz, 0.34, 0.56, 0.80,
                    new Color(18, 20, 26), fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);
            }
        }

        double bodyH = h * 0.56;
        addPart3D(buf, cx, cy + 0.25, cz, yaw, 0, 0, w, bodyH, len,
            primary, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);

        if (isTruck) {
            addPart3D(buf, cx, cy + 0.25 + bodyH, cz, yaw, 0, len * 0.28, w * 0.86, h * 0.44, len * 0.28,
                accent, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);
        } else {
            addTaperedCabin3D(buf, cx, cy + 0.25 + bodyH, cz, yaw, 0, -len * 0.05,
                w * 0.84, w * 0.68, h * 0.44, len * 0.52, len * 0.34,
                new Color(22, 28, 40), new Color(18, 26, 42), primary, fogColor,
                camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);
        }

        double lightZ = oncoming ? (len * 0.505) : (-len * 0.505);
        Color lightCol = oncoming ? new Color(255, 255, 220) : new Color(255, 25, 45);
        addPart3D(buf, cx, cy + 0.52, cz, yaw, 0, lightZ, w * 0.88, 0.16, 0.10,
            lightCol, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);

        if (isPolice) {
            boolean flash = (System.currentTimeMillis() / 110) % 2 == 0;
            addPart3D(buf, cx, cy + h + 0.34, cz, yaw, -0.45, 0, 0.68, 0.22, 0.34,
                flash ? Color.RED : Color.BLUE, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);
            addPart3D(buf, cx, cy + h + 0.34, cz, yaw, 0.45, 0, 0.68, 0.22, 0.34,
                flash ? Color.BLUE : Color.RED, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);
        }
    }

    private void addPart3D(List<RenderPoly> buf, double carX, double carY, double carZ, double yaw,
                           double localX, double localZ, double w, double h, double d,
                           Color col, Color fogColor, double camX, double camY, double camZ,
                           double camYaw, double camPitch, double camRoll, double fov,
                           double scX, double scY) {
        double cos = Math.cos(yaw), sin = Math.sin(yaw);
        double wx = carX + localX * cos + localZ * sin;
        double wz = carZ - localX * sin + localZ * cos;
        addRotatedBox3D(buf, wx, carY, wz, w, h, d, yaw, col, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
    }

    private void addTaperedCabin3D(List<RenderPoly> buf, double carX, double yBase, double carZ, double yaw,
                                   double localX, double localZ, double wBot, double wTop, double h,
                                   double dBot, double dTop, Color pillarCol, Color glassCol, Color roofCol,
                                   Color fogColor, double camX, double camY, double camZ,
                                   double camYaw, double camPitch, double camRoll, double fov,
                                   double scX, double scY) {
        double cos = Math.cos(yaw), sin = Math.sin(yaw);
        double cx = carX + localX * cos + localZ * sin;
        double cz = carZ - localX * sin + localZ * cos;

        double hwb = wBot * 0.5, hdb = dBot * 0.5;
        double hwt = wTop * 0.5, hdt = dTop * 0.5;

        double[][] bOff = {{-hwb, -hdb}, {hwb, -hdb}, {hwb, hdb}, {-hwb, hdb}};
        double[][] tOff = {{-hwt, -hdt * 0.9}, {hwt, -hdt * 0.9}, {hwt, hdt * 0.75}, {-hwt, hdt * 0.75}};

        Vec3[] b = new Vec3[4];
        Vec3[] t = new Vec3[4];
        for (int i = 0; i < 4; i++) {
            b[i] = new Vec3(cx + bOff[i][0] * cos + bOff[i][1] * sin, yBase, cz - bOff[i][0] * sin + bOff[i][1] * cos);
            t[i] = new Vec3(cx + tOff[i][0] * cos + tOff[i][1] * sin, yBase + h, cz - tOff[i][0] * sin + tOff[i][1] * cos);
        }

        addQuad3D(buf, t[0], t[1], t[2], t[3], brighten(roofCol, 1.12), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
        addQuad3D(buf, b[0], b[1], t[1], t[0], glassCol, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
        addQuad3D(buf, b[2], b[3], t[3], t[2], brighten(glassCol, 1.15), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
        addQuad3D(buf, b[3], b[0], t[0], t[3], pillarCol, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
        addQuad3D(buf, b[1], b[2], t[2], t[1], pillarCol, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
    }

    private void drawBackdrop(Graphics2D g2, double camPitch, double camYaw, Color fogColor) {
        int horizonY = (int) (HEIGHT * 0.46 + Math.tan(camPitch) * 420);
        horizonY = Math.max(80, Math.min(HEIGHT - 80, horizonY));

        Color topSky = (selectedDifficulty == Difficulty.HARD) ? new Color(26, 12, 34) : new Color(22, 36, 78);
        Color midSky = (selectedDifficulty == Difficulty.HARD) ? new Color(135, 38, 65) : new Color(165, 75, 95);
        g2.setPaint(new GradientPaint(0, 0, topSky, 0, horizonY, midSky));
        g2.fillRect(0, 0, WIDTH, horizonY + 12);

        int sunX = (int) (WIDTH / 2.0 - camYaw * 350);
        g2.setPaint(new GradientPaint(0, horizonY - 90, new Color(255, 235, 110), 0, horizonY + 30, new Color(255, 85, 95)));
        g2.fillOval(sunX - 85, horizonY - 85, 170, 170);

        g2.setColor(new Color(38, 28, 56));
        int shift = (int) (camYaw * 180);
        int[] mx = {-200, -100 - shift, 120 - shift, 310 - shift, 520 - shift, 740 - shift, 960 - shift, 1200 - shift, WIDTH + 200};
        int[] my = {horizonY + 10, horizonY - 45, horizonY - 95, horizonY - 40, horizonY - 110, horizonY - 55, horizonY - 85, horizonY - 35, horizonY + 10};
        g2.fillPolygon(mx, my, mx.length);

        g2.setColor(new Color(22, 48, 44));
        g2.fillRect(0, horizonY, WIDTH, HEIGHT - horizonY);
    }

    private void addBox3D(List<RenderPoly> buf, double cx, double yBottom, double cz,
                          double w, double h, double d, Color col, Color fogColor,
                          double camX, double camY, double camZ, double camYaw, double camPitch, double camRoll, double fov) {
        addRotatedBox3D(buf, cx, yBottom, cz, w, h, d, 0, col, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);
    }

    private void addRotatedBox3D(List<RenderPoly> buf, double cx, double yBottom, double cz,
                                 double w, double h, double d, double yaw, Color col, Color fogColor,
                                 double camX, double camY, double camZ, double camYaw, double camPitch, double camRoll, double fov,
                                 double scX, double scY) {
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

        addQuad3D(buf, t[0], t[1], t[2], t[3], brighten(col, 1.15), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
        addQuad3D(buf, b[0], b[1], t[1], t[0], col, true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
        addQuad3D(buf, b[2], b[3], t[3], t[2], brighten(col, 0.92), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
        addQuad3D(buf, b[3], b[0], t[0], t[3], brighten(col, 0.82), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
        addQuad3D(buf, b[1], b[2], t[2], t[1], brighten(col, 0.75), true, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, scX, scY);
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
        addQuad3D(buf, p0, p1, p2, p3, col, outline, fogColor, camX, camY, camZ, camYaw, camPitch, camRoll, fov, WIDTH * 0.5, HEIGHT * 0.46);
    }

    private void addQuad3D(List<RenderPoly> buf, Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, Color col, boolean outline, Color fogColor,
                           double camX, double camY, double camZ, double camYaw, double camPitch, double camRoll, double fov,
                           double scX, double scY) {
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
            xs[i] = (int) (scX + (v.x / v.z) * fov);
            ys[i] = (int) (scY - (v.y / v.z) * fov);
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
    // UI / UX: GARAGE SHOWROOM, LIFELINE HEARTS HUD & PROXIMITY RADAR
    // =========================================================================
    private void drawMenuOverlay(Graphics2D g2) {
        g2.setColor(new Color(6, 9, 20, 205));
        g2.fillRect(0, 0, WIDTH, HEIGHT);

        g2.setFont(new Font("SansSerif", Font.BOLD, 40));
        g2.setColor(new Color(255, 210, 75));
        String title = "APEX HORIZON 3D — GARAGE & SHOWROOM";
        g2.drawString(title, (WIDTH - g2.getFontMetrics().stringWidth(title)) / 2, 54);

        Difficulty[] diffs = Difficulty.values();
        int dW = 340, dH = 54, dGap = 18;
        int dStartX = (WIDTH - (dW * 3 + dGap * 2)) / 2;

        for (int i = 0; i < diffs.length; i++) {
            Difficulty d = diffs[i];
            int dx = dStartX + i * (dW + dGap);
            int dy = 74;
            diffCardBounds[i] = new Rectangle(dx, dy, dW, dH);
            boolean isSel = (d == selectedDifficulty);

            g2.setColor(isSel ? new Color(26, 36, 64, 245) : new Color(14, 18, 34, 210));
            g2.fillRoundRect(dx, dy, dW, dH, 12, 12);
            g2.setStroke(new BasicStroke(isSel ? 2.5f : 1f));
            g2.setColor(isSel ? d.color : new Color(60, 75, 105));
            g2.drawRoundRect(dx, dy, dW, dH, 12, 12);
            g2.setStroke(new BasicStroke(1f));

            g2.setFont(new Font("SansSerif", Font.BOLD, 17));
            g2.setColor(isSel ? d.color : Color.GRAY);
            g2.drawString(d.label, dx + 14, dy + 23);

            g2.setFont(new Font("SansSerif", Font.BOLD, 10));
            g2.setColor(isSel ? Color.WHITE : Color.DARK_GRAY);
            g2.drawString(d.desc, dx + 14, dy + 42);
        }

        CarSpec activeSpec = garage[selectedCarIndex];
        int showX = 60, showY = 144, showW = WIDTH - 120, showH = 225;
        g2.setColor(new Color(12, 17, 32, 235));
        g2.fillRoundRect(showX, showY, showW, showH, 18, 18);
        g2.setColor(new Color(0, 235, 255, 110));
        g2.drawRoundRect(showX, showY, showW, showH, 18, 18);

        int stageCX = showX + 270;
        int stageCY = showY + 150;
        g2.setColor(new Color(0, 210, 255, 35));
        g2.fillOval(stageCX - 165, stageCY - 22, 330, 56);
        g2.setColor(new Color(0, 235, 255, 140));
        g2.drawOval(stageCX - 165, stageCY - 22, 330, 56);

        List<RenderPoly> previewPolys = new ArrayList<>(250);
        addSculptedPlayerCar3D(previewPolys, 0, -0.75, 6.6, animTime * 0.85,
            activeSpec, false, false, false, new Color(12, 17, 32),
            0, 1.35, 0, 0, -0.16, 0, 440.0, stageCX, stageCY - 28);
        previewPolys.sort((a, b) -> Double.compare(b.avgZ, a.avgZ));
        for (RenderPoly p : previewPolys) {
            g2.setColor(p.color);
            g2.fillPolygon(p.xs, p.ys, p.count);
            if (p.outline) {
                g2.setColor(new Color(0, 0, 0, 55));
                g2.drawPolygon(p.xs, p.ys, p.count);
            }
        }

        int infoX = showX + 510;
        g2.setFont(new Font("SansSerif", Font.BOLD, 12));
        g2.setColor(new Color(0, 235, 255));
        g2.drawString("LIVE 3D SHOWROOM • USE [LEFT / RIGHT] OR CLICK CARD BELOW", infoX, showY + 34);

        g2.setFont(new Font("SansSerif", Font.BOLD, 32));
        g2.setColor(Color.WHITE);
        g2.drawString(activeSpec.name, infoX, showY + 70);

        g2.setFont(new Font("SansSerif", Font.BOLD, 13));
        g2.setColor(activeSpec.accent);
        g2.drawString(activeSpec.tag + "   •   PERK: " + activeSpec.perk, infoX, showY + 94);

        drawStatRow(g2, "TOP SPEED", (activeSpec.maxSpeed - 135) / 38.0 * 100, infoX, showY + 122, 460, new Color(0, 220, 255));
        drawStatRow(g2, "HANDLING", (activeSpec.steerSpeed - 15.0) / 12.0 * 100, infoX, showY + 158, 460, new Color(90, 255, 140));
        drawStatRow(g2, "ARMOR", activeSpec.maxArmor / 150.0 * 100, infoX, showY + 194, 460, new Color(255, 95, 70));

        int cardW = 246, cardH = 195, gap = 18;
        int startX = (WIDTH - (cardW * 4 + gap * 3)) / 2;

        for (int i = 0; i < garage.length; i++) {
            CarSpec c = garage[i];
            int cx = startX + i * (cardW + gap);
            int cy = 386;
            carCardBounds[i] = new Rectangle(cx, cy, cardW, cardH);
            boolean sel = (i == selectedCarIndex);

            g2.setColor(sel ? new Color(24, 38, 68, 245) : new Color(14, 18, 34, 215));
            g2.fillRoundRect(cx, cy, cardW, cardH, 14, 14);
            g2.setStroke(new BasicStroke(sel ? 3f : 1f));
            g2.setColor(sel ? new Color(0, 235, 255) : new Color(65, 80, 115));
            g2.drawRoundRect(cx, cy, cardW, cardH, 14, 14);
            g2.setStroke(new BasicStroke(1f));

            g2.setColor(c.primary);
            g2.fillRoundRect(cx + 16, cy + 14, cardW - 32, 9, 5, 5);

            g2.setFont(new Font("SansSerif", Font.BOLD, 19));
            g2.setColor(Color.WHITE);
            g2.drawString((i + 1) + ". " + c.name, cx + 16, cy + 48);

            g2.setFont(new Font("SansSerif", Font.BOLD, 10));
            g2.setColor(c.accent);
            g2.drawString(c.tag, cx + 16, cy + 65);

            drawStatRow(g2, "SPEED", (c.maxSpeed - 135) / 38.0 * 100, cx + 16, cy + 88, cardW - 32, new Color(0, 220, 255));
            drawStatRow(g2, "GRIP", (c.steerSpeed - 15.0) / 12.0 * 100, cx + 16, cy + 122, cardW - 32, new Color(90, 255, 140));
            drawStatRow(g2, "ARMOR", c.maxArmor / 150.0 * 100, cx + 16, cy + 156, cardW - 32, new Color(255, 95, 70));
        }

        int btnW = 460, btnH = 54;
        int btnX = (WIDTH - btnW) / 2;
        int btnY = 602;
        raceButtonBounds = new Rectangle(btnX, btnY, btnW, btnH);

        g2.setColor(new Color(45, 215, 120));
        g2.fillRoundRect(btnX, btnY, btnW, btnH, 16, 16);
        g2.setFont(new Font("SansSerif", Font.BOLD, 22));
        g2.setColor(new Color(10, 16, 26));
        String go = "START RACE — " + activeSpec.name + " [ENTER]";
        g2.drawString(go, btnX + (btnW - g2.getFontMetrics().stringWidth(go)) / 2, btnY + 35);

        g2.setFont(new Font("SansSerif", Font.BOLD, 13));
        g2.setColor(new Color(200, 215, 235));
        String controls = "WASD / Arrows: Steer   |   SPACE: Power Drift   |   SHIFT: Nitro   |   C: Camera   |   P: Pause";
        g2.drawString(controls, (WIDTH - g2.getFontMetrics().stringWidth(controls)) / 2, 688);
    }

    private void drawStatRow(Graphics2D g2, String label, double pct, int x, int y, int barW, Color col) {
        g2.setFont(new Font("SansSerif", Font.BOLD, 10));
        g2.setColor(Color.LIGHT_GRAY);
        g2.drawString(label, x, y);
        g2.setColor(new Color(38, 46, 68));
        g2.fillRoundRect(x, y + 5, barW, 8, 4, 4);
        g2.setColor(col);
        g2.fillRoundRect(x, y + 5, (int) (barW * Math.max(10, Math.min(100, pct)) / 100.0), 8, 4, 4);
    }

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
        g2.drawString(spec.name + " • " + selectedDifficulty.label, 34, 68);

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
        for (RoadHurdle h : hurdles) {
            double dz = h.z - playerZ;
            if (!h.hit && dz > 0 && dz < 220) {
                int bx = radX + 16 + (int) ((dz / 220.0) * (radW - 26));
                double hRel = Math.max(-1.0, Math.min(1.0, h.laneOffset / ROAD_HALF_WIDTH));
                int by = radY + radH / 2 + (int) (hRel * (radH * 0.38));
                g2.setColor(h.type == HurdleType.OIL_SLICK ? Color.MAGENTA : Color.YELLOW);
                g2.fillRect(bx - 2, by - 3, 4, 6);
            }
        }
        for (LifelinePickup lp : pickups) {
            double dz = lp.z - playerZ;
            if (!lp.collected && dz > 0 && dz < 220) {
                int bx = radX + 16 + (int) ((dz / 220.0) * (radW - 26));
                double lRel = Math.max(-1.0, Math.min(1.0, lp.laneOffset / ROAD_HALF_WIDTH));
                int by = radY + radH / 2 + (int) (lRel * (radH * 0.38));
                g2.setColor(new Color(80, 255, 140));
                g2.fillOval(bx - 3, by - 3, 6, 6);
            }
        }

        // Top-Right Lifelines (Hearts) + Armor + Nitro Gauges
        g2.setColor(new Color(10, 14, 26, 215));
        g2.fillRoundRect(WIDTH - 303, 16, 285, 88, 16, 16);
        g2.setColor(new Color(255, 255, 255, 35));
        g2.drawRoundRect(WIDTH - 303, 16, 285, 88, 16, 16);

        g2.setFont(new Font("SansSerif", Font.BOLD, 11));
        g2.setColor(Color.LIGHT_GRAY);
        g2.drawString("LIFELINES", WIDTH - 285, 34);
        for (int i = 0; i < MAX_LIFELINES; i++) {
            int hx = WIDTH - 210 + i * 32;
            int hy = 22;
            boolean active = (i < lifelines);
            g2.setColor(active ? new Color(255, 65, 95) : new Color(45, 52, 72));
            g2.fillOval(hx, hy, 10, 10);
            g2.fillOval(hx + 8, hy, 10, 10);
            int[] px = {hx - 1, hx + 19, hx + 9};
            int[] py = {hy + 7, hy + 7, hy + 18};
            g2.fillPolygon(px, py, 3);
        }

        drawBar(g2, "ARMOR", armor / spec.maxArmor * 100.0, WIDTH - 285, 48, new Color(245, 65, 90));
        drawBar(g2, "NITRO", nitro, WIDTH - 285, 74, new Color(0, 210, 255));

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

        g2.setColor(new Color(10, 14, 26, 185));
        g2.fillRoundRect(18, HEIGHT - 48, 320, 30, 10, 10);
        g2.setFont(new Font("SansSerif", Font.BOLD, 11));
        g2.setColor(new Color(195, 210, 230));
        g2.drawString("[C] " + (hoodCamera ? "HOOD CAM" : "CHASE CAM") + "   •   [P] PAUSE   •   [M] AUDIO", 30, HEIGHT - 29);

        if (bannerTimer > 0 && !bannerText.isEmpty()) {
            g2.setFont(new Font("SansSerif", Font.BOLD, 21));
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
        g2.fillRoundRect(bx, y, 195, 13, 6, 6);
        g2.setColor(col);
        g2.fillRoundRect(bx, y, (int) (195 * Math.max(0, Math.min(100, pct)) / 100.0), 13, 6, 6);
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

        g2.setFont(new Font("SansSerif", Font.BOLD, 42));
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
        String s2 = "Press R to Retry   |   Press ESC for Garage & Vehicle Selection";
        g2.drawString(s2, (WIDTH - g2.getFontMetrics().stringWidth(s2)) / 2, HEIGHT / 2 + 88);
    }

    // =========================================================================
    // KEYBOARD & MOUSE CONTROLS
    // =========================================================================
    @Override
    public void mousePressed(MouseEvent e) {
        if (state != State.MENU) return;
        Point p = e.getPoint();

        Difficulty[] diffs = Difficulty.values();
        for (int i = 0; i < diffCardBounds.length; i++) {
            if (diffCardBounds[i] != null && diffCardBounds[i].contains(p)) {
                selectedDifficulty = diffs[i];
                soundEngine.triggerTone(740.0, 2000);
                return;
            }
        }
        for (int i = 0; i < carCardBounds.length; i++) {
            if (carCardBounds[i] != null && carCardBounds[i].contains(p)) {
                selectedCarIndex = i;
                soundEngine.triggerTone(620.0, 2000);
                return;
            }
        }
        if (raceButtonBounds.contains(p)) {
            startNewRun();
        }
    }

    @Override public void mouseClicked(MouseEvent e) {}
    @Override public void mouseReleased(MouseEvent e) {}
    @Override public void mouseEntered(MouseEvent e) {}
    @Override public void mouseExited(MouseEvent e) {}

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
            } else if (code >= KeyEvent.VK_1 && code <= KeyEvent.VK_4) {
                selectedCarIndex = code - KeyEvent.VK_1;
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
    private enum HurdleType { BARRIER, SPIKE_STRIP, OIL_SLICK }

    private class TrafficVehicle {
        double z, speed, laneOffset, targetLaneOffset, laneYaw, width, height, length;
        Color primary, accent;
        boolean isPolice, oncoming, isTruck, nearMissed = false;
        double laneSwitchTimer;

        TrafficVehicle(double z, double speed, int type, double laneOffset, boolean oncoming) {
            this.z = z;
            this.speed = speed;
            this.laneOffset = laneOffset;
            this.targetLaneOffset = laneOffset;
            this.oncoming = oncoming;
            this.laneSwitchTimer = 1.4 + rng.nextDouble() * 2.5;
            this.isPolice = (type == 3);
            this.isTruck = (type == 2);

            if (isTruck) {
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

        double getWorldX() { return getRoadCenterX(z) + laneOffset; }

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

    private class RoadHurdle {
        double z, laneOffset, width;
        HurdleType type;
        boolean hit = false;

        RoadHurdle(double z, double laneOffset, double width, HurdleType type) {
            this.z = z;
            this.laneOffset = laneOffset;
            this.width = width;
            this.type = type;
        }

        double getWorldX() { return getRoadCenterX(z) + laneOffset; }
    }

    private class BoostGate {
        double z, laneOffset;
        boolean collected = false;
        BoostGate(double z, double laneOffset) { this.z = z; this.laneOffset = laneOffset; }
        double getWorldX() { return getRoadCenterX(z) + laneOffset; }
    }

    private class LifelinePickup {
        double z, laneOffset;
        boolean collected = false;
        LifelinePickup(double z, double laneOffset) { this.z = z; this.laneOffset = laneOffset; }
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
            frame.add(new Game2());
            frame.pack();
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        });
    }
}