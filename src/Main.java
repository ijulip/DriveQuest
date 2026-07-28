package com.equipochihuahua.drivequest;

import java.io.Serializable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Scanner;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * =====================================================================================
 * DRIVEQUEST - SISTEMA INTEGRAL DE SEGURIDAD VIAL Y GAMIFICACIÓN
 * Desarrollado por: Equipo Chihuahua
 *
 * Módulo Principal Unificado de Arquitectura Backend en Java.
 * Incluye:
 *  1. Modelos de Datos Entidad (Domain Models & DTOs)
 *  2. Generador DDL de Esquema SQL (PostgreSQL / MySQL)
 *  3. Repositorios de Persistencia de Datos (In-Memory / JDBC Standard)
 *  4. Motor Anti-Trampas & Validación Geodésica/Telemetría (Fuerza G, Mock GPS)
 *  5. Motor de Puntos, Rangos y Gamificación
 *  6. Módulo de Excepciones y Emergencias
 *  7. Catálogo de Recompensas y Canje
 *  8. Simulador de Telemetría en Tiempo Real y Consola CLI Interactiva
 * =====================================================================================
 */
public class DriveQuestApp {

    public static void main(String[] args) {
        // Inicialización del sistema central
        DriveQuestEngine engine = new DriveQuestEngine();
        engine.bootstrap();

        // Inicio del portal de la consola interactiva
        InteractiveConsoleCLI console = new InteractiveConsoleCLI(engine);
        console.start();
    }
}

// =====================================================================================
// SECCIÓN 1: ENUMERACIONES Y CONSTANTES DEL SISTEMA
// =====================================================================================

enum RankLevel {
    BRONCE(1.0, 0),
    PLATA(1.2, 500),
    ORO(1.5, 1500),
    PLATINO(2.0, 3500);

    private final double multiplier;
    private final int requiredPoints;

    RankLevel(double multiplier, int requiredPoints) {
        this.multiplier = multiplier;
        this.requiredPoints = requiredPoints;
    }

    public double getMultiplier() {
        return multiplier;
    }

    public int getRequiredPoints() {
        return requiredPoints;
    }

    public static RankLevel calculateRank(int totalGreenPoints) {
        if (totalGreenPoints >= PLATINO.requiredPoints) return PLATINO;
        if (totalGreenPoints >= ORO.requiredPoints) return ORO;
        if (totalGreenPoints >= PLATA.requiredPoints) return PLATA;
        return BRONCE;
    }
}

enum InfractionType {
    EXCESO_VELOCIDAD(15, "Exceso de velocidad detectado sobre límite de zona."),
    FRENADO_BRUSCO(10, "Desaceleración violenta superior al umbral seguro."),
    ACELERACION_AGRESIVA(8, "Aceleración intempestiva fuera de norma."),
    GIRO_BRUSCO(8, "Cambio de dirección agresivo registrado por giroscopio."),
    USO_CELULAR(25, "Uso activo o interacción con la pantalla durante conducción."),
    MOCK_GPS_DETECTADO(100, "Intento de alteración o falsificación de ubicación GPS.");

    private final int basePenaltyPoints;
    private final String description;

    InfractionType(int basePenaltyPoints, String description) {
        this.basePenaltyPoints = basePenaltyPoints;
        this.description = description;
    }

    public int getBasePenaltyPoints() {
        return basePenaltyPoints;
    }

    public String getDescription() {
        return description;
    }
}

enum TripStatus {
    EN_PROGRESO,
    FINALIZADO_OK,
    CANCELADO_POR_TRAMPA,
    PROCESANDO
}

enum EmergencyStatus {
    PENDIENTE,
    APROBADO,
    RECHAZADO
}

enum FuelType {
    GASOLINA,
    ELECTRICIDAD,
    DIESEL,
    HIBRIDO
}

// =====================================================================================
// SECCIÓN 2: MODELOS DE DOMINIO Y ENTIDADES
// =====================================================================================

class Coordinate implements Serializable {
    private final double latitude;
    private final double longitude;
    private final double altitude;
    private final long timestamp;

    public Coordinate(double latitude, double longitude, double altitude, long timestamp) {
        this.latitude = latitude;
        this.longitude = longitude;
        this.altitude = altitude;
        this.timestamp = timestamp;
    }

    public double getLatitude() { return latitude; }
    public double getLongitude() { return longitude; }
    public double getAltitude() { return altitude; }
    public long getTimestamp() { return timestamp; }

    @Override
    public String toString() {
        return String.format("(Lat: %.6f, Lon: %.6f, Alt: %.1fm)", latitude, longitude, altitude);
    }
}

class TelemetryTick implements Serializable {
    private final Coordinate coordinate;
    private final double speedKmh;
    private final double accelX; // m/s^2
    private final double accelY; // m/s^2
    private final double accelZ; // m/s^2
    private final double gyroX;  // rad/s
    private final double gyroY;  // rad/s
    private final double gyroZ;  // rad/s
    private final boolean mockGpsFlag;
    private final boolean screenOn;

    public TelemetryTick(Coordinate coordinate, double speedKmh, double accelX, double accelY, double accelZ,
                         double gyroX, double gyroY, double gyroZ, boolean mockGpsFlag, boolean screenOn) {
        this.coordinate = coordinate;
        this.speedKmh = speedKmh;
        this.accelX = accelX;
        this.accelY = accelY;
        this.accelZ = accelZ;
        this.gyroX = gyroX;
        this.gyroY = gyroY;
        this.gyroZ = gyroZ;
        this.mockGpsFlag = mockGpsFlag;
        this.screenOn = screenOn;
    }

    public Coordinate getCoordinate() { return coordinate; }
    public double getSpeedKmh() { return speedKmh; }
    public double getAccelX() { return accelX; }
    public double getAccelY() { return accelY; }
    public double getAccelZ() { return accelZ; }
    public double getGyroX() { return gyroX; }
    public double getGyroY() { return gyroY; }
    public double getGyroZ() { return gyroZ; }
    public boolean isMockGpsFlag() { return mockGpsFlag; }
    public boolean isScreenOn() { return screenOn; }

    /**
     * Calcula la magnitud vectorial total de aceleración (Fuerza G equivalente).
     */
    public double calculateVectorMagnitude() {
        return Math.sqrt(accelX * accelX + accelY * accelY + accelZ * accelZ);
    }
}

class User implements Serializable {
    private final String id;
    private String username;
    private String fullName;
    private String email;
    private String passwordHash;
    private int greenPoints;
    private int redPoints;
    private RankLevel currentRank;
    private int streakDays;
    private boolean blocked;
    private final LocalDateTime createdAt;

    public User(String id, String username, String fullName, String email, String passwordHash) {
        this.id = id;
        this.username = username;
        this.fullName = fullName;
        this.email = email;
        this.passwordHash = passwordHash;
        this.greenPoints = 0;
        this.redPoints = 0;
        this.currentRank = RankLevel.BRONCE;
        this.streakDays = 0;
        this.blocked = false;
        this.createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public String getUsername() { return username; }
    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public int getGreenPoints() { return greenPoints; }
    public int getRedPoints() { return redPoints; }
    public RankLevel getCurrentRank() { return currentRank; }
    public int getStreakDays() { return streakDays; }
    public boolean isBlocked() { return blocked; }
    public LocalDateTime getCreatedAt() { return createdAt; }

    public void setGreenPoints(int greenPoints) {
        this.greenPoints = Math.max(0, greenPoints);
        this.currentRank = RankLevel.calculateRank(this.greenPoints);
    }

    public void setRedPoints(int redPoints) {
        this.redPoints = Math.max(0, redPoints);
    }

    public void addGreenPoints(int points) {
        setGreenPoints(this.greenPoints + points);
    }

    public void addRedPoints(int points) {
        setRedPoints(this.redPoints + points);
    }

    public void deductGreenPoints(int points) {
        setGreenPoints(this.greenPoints - points);
    }

    public void incrementStreak() { this.streakDays++; }
    public void resetStreak() { this.streakDays = 0; }
    public void setBlocked(boolean blocked) { this.blocked = blocked; }

    @Override
    public String toString() {
        return String.format("User[%s | %s | Rank: %s | Green: %d | Red: %d | Racha: %d días]",
                username, fullName, currentRank, greenPoints, redPoints, streakDays);
    }
}

class Trip implements Serializable {
    private final String id;
    private final String userId;
    private final LocalDateTime startTime;
    private LocalDateTime endTime;
    private double totalDistanceKm;
    private int greenPointsEarned;
    private int redPointsIncurred;
    private TripStatus status;
    private final List<TelemetryTick> telemetryStream;
    private final List<InfractionRecord> infractions;

    public Trip(String id, String userId) {
        this.id = id;
        this.userId = userId;
        this.startTime = LocalDateTime.now();
        this.totalDistanceKm = 0.0;
        this.greenPointsEarned = 0;
        this.redPointsIncurred = 0;
        this.status = TripStatus.EN_PROGRESO;
        this.telemetryStream = new ArrayList<>();
        this.infractions = new ArrayList<>();
    }

    public String getId() { return id; }
    public String getUserId() { return userId; }
    public LocalDateTime getStartTime() { return startTime; }
    public LocalDateTime getEndTime() { return endTime; }
    public double getTotalDistanceKm() { return totalDistanceKm; }
    public int getGreenPointsEarned() { return greenPointsEarned; }
    public int getRedPointsIncurred() { return redPointsIncurred; }
    public TripStatus getStatus() { return status; }
    public List<TelemetryTick> getTelemetryStream() { return Collections.unmodifiableList(telemetryStream); }
    public List<InfractionRecord> getInfractions() { return Collections.unmodifiableList(infractions); }

    public void addTelemetryTick(TelemetryTick tick) {
        this.telemetryStream.add(tick);
    }

    public void addInfraction(InfractionRecord infraction) {
        this.infractions.add(infraction);
        this.redPointsIncurred += infraction.getPenaltyPoints();
    }

    public void finishTrip(double totalDistanceKm, int greenPointsEarned) {
        this.endTime = LocalDateTime.now();
        this.totalDistanceKm = totalDistanceKm;
        this.greenPointsEarned = greenPointsEarned;
        this.status = TripStatus.FINALIZADO_OK;
    }

    public void cancelTripDueToFraud() {
        this.endTime = LocalDateTime.now();
        this.status = TripStatus.CANCELADO_POR_TRAMPA;
    }
}

class InfractionRecord implements Serializable {
    private final String id;
    private final String tripId;
    private final String userId;
    private final InfractionType type;
    private final int penaltyPoints;
    private final Coordinate coordinate;
    private final LocalDateTime timestamp;
    private final String details;

    public InfractionRecord(String id, String tripId, String userId, InfractionType type,
                            int penaltyPoints, Coordinate coordinate, String details) {
        this.id = id;
        this.tripId = tripId;
        this.userId = userId;
        this.type = type;
        this.penaltyPoints = penaltyPoints;
        this.coordinate = coordinate;
        this.timestamp = LocalDateTime.now();
        this.details = details;
    }

    public String getId() { return id; }
    public String getTripId() { return tripId; }
    public String getUserId() { return userId; }
    public InfractionType getType() { return type; }
    public int getPenaltyPoints() { return penaltyPoints; }
    public Coordinate getCoordinate() { return coordinate; }
    public LocalDateTime getTimestamp() { return timestamp; }
    public String getDetails() { return details; }
}

class EmergencyWaiverRequest implements Serializable {
    private final String id;
    private final String userId;
    private final String tripId;
    private final String reason;
    private final String proofDescription;
    private EmergencyStatus status;
    private final LocalDateTime requestedAt;
    private LocalDateTime reviewedAt;

    public EmergencyWaiverRequest(String id, String userId, String tripId, String reason, String proofDescription) {
        this.id = id;
        this.userId = userId;
        this.tripId = tripId;
        this.reason = reason;
        this.proofDescription = proofDescription;
        this.status = EmergencyStatus.PENDIENTE;
        this.requestedAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public String getUserId() { return userId; }
    public String getTripId() { return tripId; }
    public String getReason() { return reason; }
    public String getProofDescription() { return proofDescription; }
    public EmergencyStatus getStatus() { return status; }
    public LocalDateTime getRequestedAt() { return requestedAt; }
    public LocalDateTime getReviewedAt() { return reviewedAt; }

    public void approve() {
        this.status = EmergencyStatus.APROBADO;
        this.reviewedAt = LocalDateTime.now();
    }

    public void reject() {
        this.status = EmergencyStatus.RECHAZADO;
        this.reviewedAt = LocalDateTime.now();
    }
}

class RewardOffer implements Serializable {
    private final String id;
    private final String title;
    private final String partnerName;
    private final FuelType fuelType;
    private final int requiredGreenPoints;
    private final double discountPercentage;
    private final BigDecimal maxAmountDiscount;

    public RewardOffer(String id, String title, String partnerName, FuelType fuelType,
                       int requiredGreenPoints, double discountPercentage, BigDecimal maxAmountDiscount) {
        this.id = id;
        this.title = title;
        this.partnerName = partnerName;
        this.fuelType = fuelType;
        this.requiredGreenPoints = requiredGreenPoints;
        this.discountPercentage = discountPercentage;
        this.maxAmountDiscount = maxAmountDiscount;
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getPartnerName() { return partnerName; }
    public FuelType getFuelType() { return fuelType; }
    public int getRequiredGreenPoints() { return requiredGreenPoints; }
    public double getDiscountPercentage() { return discountPercentage; }
    public BigDecimal getMaxAmountDiscount() { return maxAmountDiscount; }
}

class RedemptionCoupon implements Serializable {
    private final String couponCode;
    private final String userId;
    private final String rewardId;
    private final LocalDateTime redeemedAt;
    private boolean used;

    public RedemptionCoupon(String couponCode, String userId, String rewardId) {
        this.couponCode = couponCode;
        this.userId = userId;
        this.rewardId = rewardId;
        this.redeemedAt = LocalDateTime.now();
        this.used = false;
    }

    public String getCouponCode() { return couponCode; }
    public String getUserId() { return userId; }
    public String getRewardId() { return rewardId; }
    public LocalDateTime getRedeemedAt() { return redeemedAt; }
    public boolean isUsed() { return used; }

    public void markAsUsed() { this.used = true; }
}

// =====================================================================================
// SECCIÓN 3: ESQUEMA Y GENERADOR DDL SQL (POSTGRESQL / MYSQL)
// =====================================================================================

class SqlSchemaGenerator {

    public static String generateFullSchema() {
        return """
            -- ========================================================================
            -- ESQUEMA OFICIAL DE BASE DE DATOS DRIVEQUEST (PostgreSQL Compatible)
            -- Creado por: Equipo Chihuahua
            -- ========================================================================

            CREATE TABLE IF NOT EXISTS usuarios (
                id VARCHAR(36) PRIMARY KEY,
                username VARCHAR(50) UNIQUE NOT NULL,
                full_name VARCHAR(100) NOT NULL,
                email VARCHAR(100) UNIQUE NOT NULL,
                password_hash VARCHAR(255) NOT NULL,
                green_points INT DEFAULT 0,
                red_points INT DEFAULT 0,
                current_rank VARCHAR(20) DEFAULT 'BRONCE',
                streak_days INT DEFAULT 0,
                is_blocked BOOLEAN DEFAULT FALSE,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            );

            CREATE TABLE IF NOT EXISTS viajes (
                id VARCHAR(36) PRIMARY KEY,
                user_id VARCHAR(36) NOT NULL,
                start_time TIMESTAMP NOT NULL,
                end_time TIMESTAMP,
                total_distance_km NUMERIC(8,2) DEFAULT 0.0,
                green_points_earned INT DEFAULT 0,
                red_points_incurred INT DEFAULT 0,
                status VARCHAR(30) DEFAULT 'EN_PROGRESO',
                CONSTRAINT fk_viajes_usuario FOREIGN KEY (user_id) REFERENCES usuarios(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS infracciones (
                id VARCHAR(36) PRIMARY KEY,
                trip_id VARCHAR(36) NOT NULL,
                user_id VARCHAR(36) NOT NULL,
                type VARCHAR(50) NOT NULL,
                penalty_points INT NOT NULL,
                latitude NUMERIC(10,6),
                longitude NUMERIC(10,6),
                details TEXT,
                timestamp TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                CONSTRAINT fk_infraccion_viaje FOREIGN KEY (trip_id) REFERENCES viajes(id) ON DELETE CASCADE,
                CONSTRAINT fk_infraccion_usuario FOREIGN KEY (user_id) REFERENCES usuarios(id) ON DELETE CASCADE
            );

            CREATE TABLE IF NOT EXISTS solicitudes_emergencia (
                id VARCHAR(36) PRIMARY KEY,
                user_id VARCHAR(36) NOT NULL,
                trip_id VARCHAR(36) NOT NULL,
                reason TEXT NOT NULL,
                proof_description TEXT,
                status VARCHAR(20) DEFAULT 'PENDIENTE',
                requested_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                reviewed_at TIMESTAMP,
                CONSTRAINT fk_emergencia_usuario FOREIGN KEY (user_id) REFERENCES usuarios(id),
                CONSTRAINT fk_emergencia_viaje FOREIGN KEY (trip_id) REFERENCES viajes(id)
            );

            CREATE TABLE IF NOT EXISTS recompensas (
                id VARCHAR(36) PRIMARY KEY,
                title VARCHAR(100) NOT NULL,
                partner_name VARCHAR(100) NOT NULL,
                fuel_type VARCHAR(20) NOT NULL,
                required_green_points INT NOT NULL,
                discount_percentage NUMERIC(5,2) NOT NULL,
                max_amount_discount NUMERIC(10,2) NOT NULL
            );

            CREATE TABLE IF NOT EXISTS cupones_canjeados (
                coupon_code VARCHAR(50) PRIMARY KEY,
                user_id VARCHAR(36) NOT NULL,
                reward_id VARCHAR(36) NOT NULL,
                redeemed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                is_used BOOLEAN DEFAULT FALSE,
                CONSTRAINT fk_cupon_usuario FOREIGN KEY (user_id) REFERENCES usuarios(id),
                CONSTRAINT fk_cupon_recompensa FOREIGN KEY (reward_id) REFERENCES recompensas(id)
            );

            -- INDICES PARA OPTIMIZACIÓN DE CONSULTAS GEOSPATIALES Y TELEMETRÍA
            CREATE INDEX IF NOT EXISTS idx_viajes_usuario ON viajes(user_id);
            CREATE INDEX IF NOT EXISTS idx_infracciones_viaje ON infracciones(trip_id);
            CREATE INDEX IF NOT EXISTS idx_infracciones_coordenadas ON infracciones(latitude, longitude);
            """;
    }
}

// =====================================================================================
// SECCIÓN 4: REPOSITORIOS Y CAPA DE PERSISTENCIA EN MEMORIA
// =====================================================================================

interface UserRepository {
    User save(User user);
    Optional<User> findById(String id);
    Optional<User> findByUsername(String username);
    List<User> findAllOrderByGreenPointsDesc();
}

interface TripRepository {
    Trip save(Trip trip);
    Optional<Trip> findById(String id);
    List<Trip> findByUserId(String userId);
}

interface InfractionRepository {
    InfractionRecord save(InfractionRecord record);
    List<InfractionRecord> findByTripId(String tripId);
}

interface EmergencyRepository {
    EmergencyWaiverRequest save(EmergencyWaiverRequest request);
    Optional<EmergencyWaiverRequest> findById(String id);
    List<EmergencyWaiverRequest> findPendingRequests();
}

interface RewardRepository {
    RewardOffer save(RewardOffer offer);
    List<RewardOffer> findAll();
    Optional<RewardOffer> findById(String id);
    RedemptionCoupon saveCoupon(RedemptionCoupon coupon);
    List<RedemptionCoupon> findCouponsByUserId(String userId);
}

class InMemoryDriveQuestDatabase implements UserRepository, TripRepository, InfractionRepository, EmergencyRepository, RewardRepository {

    private final Map<String, User> usersMap = new ConcurrentHashMap<>();
    private final Map<String, Trip> tripsMap = new ConcurrentHashMap<>();
    private final Map<String, InfractionRecord> infractionsMap = new ConcurrentHashMap<>();
    private final Map<String, EmergencyWaiverRequest> emergencyMap = new ConcurrentHashMap<>();
    private final Map<String, RewardOffer> rewardsMap = new ConcurrentHashMap<>();
    private final Map<String, RedemptionCoupon> couponsMap = new ConcurrentHashMap<>();

    // --- UserRepository ---
    @Override
    public User save(User user) {
        usersMap.put(user.getId(), user);
        return user;
    }

    @Override
    public Optional<User> findById(String id) {
        return Optional.ofNullable(usersMap.get(id));
    }

    @Override
    public Optional<User> findByUsername(String username) {
        return usersMap.values().stream()
                .filter(u -> u.getUsername().equalsIgnoreCase(username))
                .findFirst();
    }

    @Override
    public List<User> findAllOrderByGreenPointsDesc() {
        return usersMap.values().stream()
                .sorted((u1, u2) -> Integer.compare(u2.getGreenPoints(), u1.getGreenPoints()))
                .collect(Collectors.toList());
    }

    // --- TripRepository ---
    @Override
    public Trip save(Trip trip) {
        tripsMap.put(trip.getId(), trip);
        return trip;
    }

    @Override
    public Optional<Trip> findById(String id) {
        return Optional.ofNullable(tripsMap.get(id));
    }

    @Override
    public List<Trip> findByUserId(String userId) {
        return tripsMap.values().stream()
                .filter(t -> t.getUserId().equals(userId))
                .collect(Collectors.toList());
    }

    // --- InfractionRepository ---
    @Override
    public InfractionRecord save(InfractionRecord record) {
        infractionsMap.put(record.getId(), record);
        return record;
    }

    @Override
    public List<InfractionRecord> findByTripId(String tripId) {
        return infractionsMap.values().stream()
                .filter(i -> i.getTripId().equals(tripId))
                .collect(Collectors.toList());
    }

    // --- EmergencyRepository ---
    @Override
    public EmergencyWaiverRequest save(EmergencyWaiverRequest request) {
        emergencyMap.put(request.getId(), request);
        return request;
    }

    @Override
    public Optional<EmergencyWaiverRequest> findById(String id) {
        return Optional.ofNullable(emergencyMap.get(id));
    }

    @Override
    public List<EmergencyWaiverRequest> findPendingRequests() {
        return emergencyMap.values().stream()
                .filter(e -> e.getStatus() == EmergencyStatus.PENDIENTE)
                .collect(Collectors.toList());
    }

    // --- RewardRepository ---
    @Override
    public RewardOffer save(RewardOffer offer) {
        rewardsMap.put(offer.getId(), offer);
        return offer;
    }

    @Override
    public List<RewardOffer> findAll() {
        return new ArrayList<>(rewardsMap.values());
    }

    @Override
    public Optional<RewardOffer> findById(String id) {
        return Optional.ofNullable(rewardsMap.get(id));
    }

    @Override
    public RedemptionCoupon saveCoupon(RedemptionCoupon coupon) {
        couponsMap.put(coupon.getCouponCode(), coupon);
        return coupon;
    }

    @Override
    public List<RedemptionCoupon> findCouponsByUserId(String userId) {
        return couponsMap.values().stream()
                .filter(c -> c.getUserId().equals(userId))
                .collect(Collectors.toList());
    }
}

// =====================================================================================
// SECCIÓN 5: MOTOR ANTI-TRAMPAS Y FÍSICA DE TELEMETRÍA
// =====================================================================================

class GeodesicMathUtils {

    private static final double EARTH_RADIUS_KM = 6371.0088;

    /**
     * Fórmula de Haversine para calcular la distancia real en KM entre dos coordenadas.
     */
    public static double calculateHaversineDistanceKm(Coordinate start, Coordinate end) {
        double lat1Rad = Math.toRadians(start.getLatitude());
        double lat2Rad = Math.toRadians(end.getLatitude());
        double deltaLat = Math.toRadians(end.getLatitude() - start.getLatitude());
        double deltaLon = Math.toRadians(end.getLongitude() - start.getLongitude());

        double a = Math.sin(deltaLat / 2) * Math.sin(deltaLat / 2) +
                Math.cos(lat1Rad) * Math.cos(lat2Rad) *
                        Math.sin(deltaLon / 2) * Math.sin(deltaLon / 2);

        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));

        return EARTH_RADIUS_KM * c;
    }
}

class AntiCheatValidatorService {

    private static final double MAX_REALISTIC_SPEED_KMH = 220.0;
    private static final double MAX_ACCELERATION_G = 1.8; // Umbral crítico de aceleración física
    private static final double GRAVITY_EARTH = 9.80665;

    public static class ValidationResult {
        private final boolean valid;
        private final String rejectionReason;

        public ValidationResult(boolean valid, String rejectionReason) {
            this.valid = valid;
            this.rejectionReason = rejectionReason;
        }

        public boolean isValid() { return valid; }
        public String getRejectionReason() { return rejectionReason; }
    }

    /**
     * Valida la integridad física y tecnológica de un Tick de Telemetría.
     */
    public ValidationResult validateTick(TelemetryTick currentTick, TelemetryTick previousTick) {
        // 1. Detección flag de Mock GPS del sistema operativo (Android/iOS)
        if (currentTick.isMockGpsFlag()) {
            return new ValidationResult(false, "Flag de 'Mock Location' o ubicación simulada activa en el dispositivo.");
        }

        // 2. Validación de velocidad máxima imposible
        if (currentTick.getSpeedKmh() > MAX_REALISTIC_SPEED_KMH) {
            return new ValidationResult(false, String.format("Velocidad numéricamente imposible (%.1f km/h).", currentTick.getSpeedKmh()));
        }

        // 3. Validación de consistencia física si hay tick previo
        if (previousTick != null) {
            double distanceKm = GeodesicMathUtils.calculateHaversineDistanceKm(previousTick.getCoordinate(), currentTick.getCoordinate());
            long timeDeltaSeconds = (currentTick.getCoordinate().getTimestamp() - previousTick.getCoordinate().getTimestamp()) / 1000;

            if (timeDeltaSeconds > 0) {
                double calculatedSpeedKmh = (distanceKm / (timeDeltaSeconds / 3600.0));

                // Teletransportación o discrepancia masiva entre GPS y velocidad reportada
                if (calculatedSpeedKmh > MAX_REALISTIC_SPEED_KMH) {
                    return new ValidationResult(false, "Incoherencia espacio-tiempo detectada: salto de coordenadas no físico.");
                }

                // Incoherencia entre Sensores Inerciales (Acelerómetro) y variación del GPS
                double accelG = currentTick.calculateVectorMagnitude() / GRAVITY_EARTH;
                if (accelG > MAX_ACCELERATION_G) {
                    return new ValidationResult(false, String.format("Aceleración inercial irreal (%.2f G) sin correlación con el vehículo.", accelG));
                }
            }
        }

        return new ValidationResult(true, "OK");
    }
}

// =====================================================================================
// SECCIÓN 6: MOTOR DE PUNTOS Y REGLAS DE GAMIFICACIÓN
// =====================================================================================

class DrivingPolicyEngine {

    public static final double HARSH_BRAKING_G_THRESHOLD = 0.45; // ~4.4 m/s^2
    public static final double HARSH_ACCEL_G_THRESHOLD = 0.40;  // ~3.9 m/s^2
    public static final double HARSH_CORNERING_GYRO_THRESHOLD = 1.2; // rad/s
    public static final double DEFAULT_SPEED_LIMIT_KMH = 80.0;

    /**
     * Evalúa un tick individual para identificar infracciones de manejo en tiempo real.
     */
    public List<InfractionType> evaluateTickInfractions(TelemetryTick tick, double speedLimitKmh) {
        List<InfractionType> detected = new ArrayList<>();

        // Exceso de velocidad
        if (tick.getSpeedKmh() > speedLimitKmh + 5.0) { // Margen de tolerancia de 5 km/h
            detected.add(InfractionType.EXCESO_VELOCIDAD);
        }

        // Frenado brusco o aceleración violenta según vector G en eje longitudinal (Y)
        double accelY_G = tick.getAccelY() / 9.80665;
        if (accelY_G < -HARSH_BRAKING_G_THRESHOLD) {
            detected.add(InfractionType.FRENADO_BRUSCO);
        } else if (accelY_G > HARSH_ACCEL_G_THRESHOLD) {
            detected.add(InfractionType.ACELERACION_AGRESIVA);
        }

        // Giro brusco según giroscopio
        if (Math.abs(tick.getGyroZ()) > HARSH_CORNERING_GYRO_THRESHOLD) {
            detected.add(InfractionType.GIRO_BRUSCO);
        }

        // Uso del celular en pantalla activa mientras el auto está en movimiento
        if (tick.isScreenOn() && tick.getSpeedKmh() > 15.0) {
            detected.add(InfractionType.USO_CELULAR);
        }

        return detected;
    }

    /**
     * Calcula los Green Points netos otorgados al finalizar un viaje limpio.
     */
    public int calculateGreenPoints(double distanceKm, RankLevel rank, int streakDays) {
        // Base: 5 Green Points por cada kilometro recorrido
        double basePoints = distanceKm * 5.0;

        // Multiplicador de Rango (Bronce 1.0, Plata 1.2, Oro 1.5, Platino 2.0)
        double rankMultiplier = rank.getMultiplier();

        // Bonificación por Racha (+5% por día de racha hasta un máximo del 50%)
        double streakBonus = 1.0 + Math.min(streakDays * 0.05, 0.50);

        return (int) Math.round(basePoints * rankMultiplier * streakBonus);
    }
}

// =====================================================================================
// SECCIÓN 7: SERVICIOS PRINCIPALES DEL SISTEMA
// =====================================================================================

class DriveQuestEngine {

    private final InMemoryDriveQuestDatabase db;
    private final AntiCheatValidatorService antiCheatValidator;
    private final DrivingPolicyEngine policyEngine;

    public DriveQuestEngine() {
        this.db = new InMemoryDriveQuestDatabase();
        this.antiCheatValidator = new AntiCheatValidatorService();
        this.policyEngine = new DrivingPolicyEngine();
    }

    public void bootstrap() {
        // Inicializar usuarios semilla
        User u1 = new User(UUID.randomUUID().toString(), "julians", "Julian Santana", "julian@utma.edu.mx", "hash123");
        u1.addGreenPoints(1200);
        u1.incrementStreak();
        u1.incrementStreak();
        db.save(u1);

        User u2 = new User(UUID.randomUUID().toString(), "chihuahua_driver", "Carlos Mendoza", "carlos@chihuahua.com", "hash456");
        u2.addGreenPoints(400);
        db.save(u2);

        // Inicializar catálogo de recompensas de prueba
        db.save(new RewardOffer(UUID.randomUUID().toString(), "10% de Descuento en Gasolina Regular", "Pemex", FuelType.GASOLINA, 300, 10.0, new BigDecimal("150.00")));
        db.save(new RewardOffer(UUID.randomUUID().toString(), "15% de Descuento en Carga Eléctrica Fast-Charge", "Tesla Supercharger / CFE", FuelType.ELECTRICIDAD, 500, 15.0, new BigDecimal("250.00")));
        db.save(new RewardOffer(UUID.randomUUID().toString(), "20% de Descuento en Gasolina Premium", "Shell", FuelType.GASOLINA, 800, 20.0, new BigDecimal("350.00")));
    }

    // --- Servicios de Usuario ---
    public User registerUser(String username, String fullName, String email, String password) {
        if (db.findByUsername(username).isPresent()) {
            throw new IllegalArgumentException("El nombre de usuario ya está registrado.");
        }
        User user = new User(UUID.randomUUID().toString(), username, fullName, email, password);
        return db.save(user);
    }

    public Optional<User> login(String username, String password) {
        return db.findByUsername(username)
                .filter(u -> u.getPasswordHash().equals(password));
    }

    public UserRepository getUserRepository() { return db; }
    public RewardRepository getRewardRepository() { return db; }
    public EmergencyRepository getEmergencyRepository() { return db; }

    // --- Servicio de Procesamiento de Viajes ---
    public Trip startTrip(String userId) {
        User user = db.findById(userId).orElseThrow(() -> new IllegalArgumentException("Usuario no encontrado."));
        if (user.isBlocked()) {
            throw new IllegalStateException("El usuario se encuentra bloqueado por actividad fraudulenta.");
        }
        Trip trip = new Trip(UUID.randomUUID().toString(), userId);
        return db.save(trip);
    }

    public boolean processTripTick(Trip trip, TelemetryTick currentTick, double speedLimitKmh) {
        TelemetryTick previousTick = trip.getTelemetryStream().isEmpty() ? null : trip.getTelemetryStream().get(trip.getTelemetryStream().size() - 1);

        // 1. Ejecutar filtro Anti-Trampas
        AntiCheatValidatorService.ValidationResult validation = antiCheatValidator.validateTick(currentTick, previousTick);
        if (!validation.isValid()) {
            trip.cancelTripDueToFraud();
            db.findById(trip.getUserId()).ifPresent(u -> {
                u.addRedPoints(InfractionType.MOCK_GPS_DETECTADO.getBasePenaltyPoints());
                u.setBlocked(true); // Bloquear cuenta por flag explícita de fraude
                db.save(u);
            });
            db.save(trip);
            System.out.println("\n[SISTEMA ANTI-TRAMPAS ALERTA RED] Viaje cancelado: " + validation.getRejectionReason());
            return false;
        }

        // 2. Registrar Tick válido
        trip.addTelemetryTick(currentTick);

        // 3. Evaluar Infracciones de Manejo
        List<InfractionType> infractions = policyEngine.evaluateTickInfractions(currentTick, speedLimitKmh);
        for (InfractionType inf : infractions) {
            InfractionRecord record = new InfractionRecord(
                    UUID.randomUUID().toString(),
                    trip.getId(),
                    trip.getUserId(),
                    inf,
                    inf.getBasePenaltyPoints(),
                    currentTick.getCoordinate(),
                    inf.getDescription()
            );
            trip.addInfraction(record);
            db.save(record);
            System.out.printf("  [!] INFRACCIÓN DETECTADA: %s (+%d Red Points)\n", inf.name(), inf.getBasePenaltyPoints());
        }

        db.save(trip);
        return true;
    }

    public Trip finalizeTrip(Trip trip) {
        if (trip.getStatus() == TripStatus.CANCELADO_POR_TRAMPA) {
            return trip;
        }

        // Calcular distancia total acumulada
        double totalDistanceKm = 0.0;
        List<TelemetryTick> stream = trip.getTelemetryStream();
        for (int i = 1; i < stream.size(); i++) {
            totalDistanceKm += GeodesicMathUtils.calculateHaversineDistanceKm(
                    stream.get(i - 1).getCoordinate(), stream.get(i).getCoordinate());
        }

        User user = db.findById(trip.getUserId()).orElseThrow();

        // Calcular Green Points
        int greenPointsEarned = 0;
        if (trip.getInfractions().isEmpty() && totalDistanceKm > 0.1) {
            greenPointsEarned = policyEngine.calculateGreenPoints(totalDistanceKm, user.getCurrentRank(), user.getStreakDays());
            user.incrementStreak();
        } else if (!trip.getInfractions().isEmpty()) {
            user.resetStreak(); // Se rompe la racha si hubo infracciones
        }

        // Aplicar puntos al balance del usuario
        user.addGreenPoints(greenPointsEarned);
        user.addRedPoints(trip.getRedPointsIncurred());

        // Resta directa de penalización Red Points sobre el balance acumulado
        if (trip.getRedPointsIncurred() > 0) {
            user.deductGreenPoints(trip.getRedPointsIncurred());
        }

        db.save(user);
        trip.finishTrip(totalDistanceKm, greenPointsEarned);
        return db.save(trip);
    }

    // --- Servicio de Canje de Recompensas ---
    public RedemptionCoupon redeemReward(String userId, String rewardId) {
        User user = db.findById(userId).orElseThrow(() -> new IllegalArgumentException("Usuario inexistente."));
        RewardOffer offer = db.findById(rewardId).orElseThrow(() -> new IllegalArgumentException("Recompensa no encontrada."));

        if (user.getGreenPoints() < offer.getRequiredGreenPoints()) {
            throw new IllegalStateException(String.format("Puntos insuficientes. Requieres %d Green Points y tienes %d.",
                    offer.getRequiredGreenPoints(), user.getGreenPoints()));
        }

        // Deducir puntos y generar cupón
        user.deductGreenPoints(offer.getRequiredGreenPoints());
        db.save(user);

        String couponCode = "DRIVEQUEST-" + offer.getPartnerName().toUpperCase() + "-" + ThreadLocalRandom.current().nextInt(100000, 999999);
        RedemptionCoupon coupon = new RedemptionCoupon(couponCode, userId, rewardId);
        return db.saveCoupon(coupon);
    }

    // --- Servicio de Emergencias ---
    public EmergencyWaiverRequest submitEmergencyWaiver(String userId, String tripId, String reason, String proof) {
        EmergencyWaiverRequest request = new EmergencyWaiverRequest(UUID.randomUUID().toString(), userId, tripId, reason, proof);
        return db.save(request);
    }

    public void processEmergencyReview(String requestId, boolean approve) {
        EmergencyWaiverRequest req = db.findById(requestId).orElseThrow(() -> new IllegalArgumentException("Solicitud no encontrada."));
        if (approve) {
            req.approve();
            // Reembolsar Red Points descontados en ese viaje
            db.findById(req.getTripId()).ifPresent(trip -> {
                db.findById(req.getUserId()).ifPresent(user -> {
                    user.setRedPoints(Math.max(0, user.getRedPoints() - trip.getRedPointsIncurred()));
                    user.addGreenPoints(trip.getRedPointsIncurred()); // Devolver puntos
                    db.save(user);
                });
            });
        } else {
            req.reject();
        }
        db.save(req);
    }
}

// =====================================================================================
// SECCIÓN 8: SIMULADOR DE TELEMETRÍA EN TIEMPO REAL
// =====================================================================================

class RealtimeTripSimulator {

    private final DriveQuestEngine engine;

    public RealtimeTripSimulator(DriveQuestEngine engine) {
        this.engine = engine;
    }

    public void runSimulationScenario(User user, int scenarioType) {
        System.out.println("\n=================================================================");
        System.out.println(" INICIANDO SIMULACIÓN DE TELEMETRÍA EN TIEMPO REAL - DRIVEQUEST");
        System.out.println(" Usuario Conductor: " + user.getFullName() + " (" + user.getCurrentRank() + ")");
        System.out.println("=================================================================\n");

        Trip trip = engine.startTrip(user.getId());
        double baseLat = 21.8818; // Aguascalientes, México
        double baseLon = -102.2916;
        long currentTime = System.currentTimeMillis();

        switch (scenarioType) {
            case 1 -> simulateCleanDrivingTrip(trip, baseLat, baseLon, currentTime);
            case 2 -> simulateAggressiveDrivingTrip(trip, baseLat, baseLon, currentTime);
            case 3 -> simulateGPSSpoofingFraudTrip(trip, baseLat, baseLon, currentTime);
            default -> System.out.println("Escenario no reconocido.");
        }

        Trip finishedTrip = engine.finalizeTrip(trip);
        printTripSummary(finishedTrip);
    }

    private void simulateCleanDrivingTrip(Trip trip, double lat, double lon, long startTime) {
        System.out.println(">>> Escenario 1: Conducción Prudente Acreditada (Respetando la ley)...");
        for (int i = 0; i < 5; i++) {
            lat += 0.001;
            lon += 0.001;
            long tickTime = startTime + (i * 3000);

            // Telemetría suave y segura
            TelemetryTick tick = new TelemetryTick(
                    new Coordinate(lat, lon, 1800.0, tickTime),
                    65.0, // Speed km/h
                    0.0, 1.2, 9.8, // Accelerometer m/s^2 (Dentro de norma)
                    0.0, 0.0, 0.1, // Gyroscope
                    false, // Mock GPS
                    false  // Screen status
            );

            System.printf("Tick %d/5 -> Lat: %.4f | Velocidad: %.1f km/h | Suave\n", (i + 1), lat, tick.getSpeedKmh());
            boolean ok = engine.processTripTick(trip, tick, 80.0);
            if (!ok) break;
            sleep(400);
        }
    }

    private void simulateAggressiveDrivingTrip(Trip trip, double lat, double lon, long startTime) {
        System.out.println(">>> Escenario 2: Conducción Imprudente (Exceso de Velocidad, Frenón y Celular)...");

        // Tick 1: Normal
        TelemetryTick t1 = new TelemetryTick(new Coordinate(lat + 0.001, lon + 0.001, 1800, startTime), 70, 0, 1.0, 9.8, 0, 0, 0, false, false);
        engine.processTripTick(trip, t1, 80.0);

        // Tick 2: Exceso de velocidad
        TelemetryTick t2 = new TelemetryTick(new Coordinate(lat + 0.003, lon + 0.003, 1800, startTime + 3000), 115, 0, 2.0, 9.8, 0, 0, 0.2, false, false);
        engine.processTripTick(trip, t2, 80.0);

        // Tick 3: Frenado brusco
        TelemetryTick t3 = new TelemetryTick(new Coordinate(lat + 0.004, lon + 0.004, 1800, startTime + 6000), 40, 0, -5.5, 9.8, 0, 0, 0.1, false, false);
        engine.processTripTick(trip, t3, 80.0);

        // Tick 4: Uso del Celular activo
        TelemetryTick t4 = new TelemetryTick(new Coordinate(lat + 0.005, lon + 0.005, 1800, startTime + 9000), 50, 0, 0.5, 9.8, 0, 0, 0.0, false, true);
        engine.processTripTick(trip, t4, 80.0);
    }

    private void simulateGPSSpoofingFraudTrip(Trip trip, double lat, double lon, long startTime) {
        System.out.println(">>> Escenario 3: Intento de Hackeo / Falsificación de GPS...");

        TelemetryTick t1 = new TelemetryTick(new Coordinate(lat, lon, 1800, startTime), 50, 0, 1.0, 9.8, 0, 0, 0, false, false);
        engine.processTripTick(trip, t1, 80.0);

        // Tick con Mock GPS Flag activado en el dispositivo
        TelemetryTick t2 = new TelemetryTick(new Coordinate(lat + 0.05, lon + 0.05, 1800, startTime + 2000), 50, 0, 1.0, 9.8, 0, 0, 0, true, false);
        engine.processTripTick(trip, t2, 80.0);
    }

    private void printTripSummary(Trip trip) {
        System.out.println("\n-----------------------------------------------------------------");
        System.out.println(" RESUMEN FINAL DEL VIAJE");
        System.out.println(" ID Viaje: " + trip.getId());
        System.out.println(" Estado: " + trip.getStatus());
        System.out.printf(" Distancia Recorrida: %.2f km\n", trip.getTotalDistanceKm());
        System.out.println(" Green Points Ganados: " + trip.getGreenPointsEarned());
        System.out.println(" Red Points Penalizados: " + trip.getRedPointsIncurred());
        System.out.println(" Infracciones Totales: " + trip.getInfractions().size());
        for (InfractionRecord inf : trip.getInfractions()) {
            System.out.println("   - " + inf.getType() + ": " + inf.getDetails());
        }
        System.out.println("-----------------------------------------------------------------\n");
    }

    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}

// =====================================================================================
// SECCIÓN 9: CONSOLA INTERACTIVA Y MENÚ DE USUARIO (CLI)
// =====================================================================================

class InteractiveConsoleCLI {

    private final DriveQuestEngine engine;
    private final Scanner scanner;
    private User currentUser;

    public InteractiveConsoleCLI(DriveQuestEngine engine) {
        this.engine = engine;
        this.scanner = new Scanner(System.in);
    }

    public void start() {
        System.out.println("""
            =================================================================
               _____  _____   _____ _   _ ______ ____  _         _____ _______ 
              |  __ \\|  __ \\|  ____| \\ | |  ____/ __ \\| |       / ____|__   __|
              | |  | | |__) | |__  |  \\| | |__ | |  | | |      | |  __   | |   
              | |  | |  _  /|  __| | . ` |  __|| |  | | |      | | |_ |  | |   
              | |__| | | \\ \\| |____| |\\  | |___| |__| | |____  | |__| |  | |   
              |_____/|_|  \\_\\______|_| \\_|______\\___\\_\\______|  \\_____|  |_|   
                                                                               
              DriveQuest v1.0.0 - Plataforma de Conducción Prudente
              Desarrollado por: Equipo Chihuahua
            =================================================================
            """);

        boolean exit = false;
        while (!exit) {
            if (currentUser == null) {
                exit = showAuthMenu();
            } else {
                exit = showMainMenu();
            }
        }
        System.out.println("\n¡Gracias por utilizar DriveQuest! Conduce con responsabilidad.");
    }

    private boolean showAuthMenu() {
        System.out.println("\n--- MENÚ DE INICIO DE SESIÓN ---");
        System.out.println("1. Iniciar Sesión");
        System.out.println("2. Registrar Nuevo Conductor");
        System.out.println("3. Ver Esquema de Base de Datos SQL (DDL)");
        System.out.println("4. Salir");
        System.out.print("Selecciona una opción: ");

        String input = scanner.nextLine();
        switch (input) {
            case "1" -> handleLogin();
            case "2" -> handleRegister();
            case "3" -> {
                System.out.println("\n" + SqlSchemaGenerator.generateFullSchema());
            }
            case "4" -> { return true; }
            default -> System.out.println("Opción no válida.");
        }
        return false;
    }

    private void handleLogin() {
        System.out.print("Usuario (ej. julians): ");
        String username = scanner.nextLine();
        System.out.print("Contraseña (ej. hash123): ");
        String password = scanner.nextLine();

        Optional<User> userOpt = engine.login(username, password);
        if (userOpt.isPresent()) {
            currentUser = userOpt.get();
            System.out.println("\n¡Bienvenido de nuevo, " + currentUser.getFullName() + "!");
        } else {
            System.out.println("\n[ERROR] Credenciales incorrectas.");
        }
    }

    private void handleRegister() {
        System.out.print("Nombre de Usuario: ");
        String username = scanner.nextLine();
        System.out.print("Nombre Completo: ");
        String fullName = scanner.nextLine();
        System.out.print("Correo Electrónico: ");
        String email = scanner.nextLine();
        System.out.print("Contraseña: ");
        String password = scanner.nextLine();

        try {
            currentUser = engine.registerUser(username, fullName, email, password);
            System.out.println("\n¡Registro exitoso! Sesión iniciada automáticamente.");
        } catch (Exception e) {
            System.out.println("\n[ERROR] " + e.getMessage());
        }
    }

    private boolean showMainMenu() {
        System.out.println("\n=================================================================");
        System.out.printf(" PERFIL: %s | Rango: %s | Green Points: %d | Red Points: %d\n",
                currentUser.getFullName(), currentUser.getCurrentRank(),
                currentUser.getGreenPoints(), currentUser.getRedPoints());
        System.out.println("=================================================================");
        System.out.println("1. Simular Viaje en Tiempo Real (Probar Motor de Manejo)");
        System.out.println("2. Catálogo de Recompensas y Canje de Descuentos");
        System.out.println("3. Ver Mis Cupones Canjeados");
        System.out.println("4. Solicitar Excepción por Emergencia Médica / Vial");
        System.out.println("5. Ver Tabla de Clasificación de Conductores (Leaderboard)");
        System.out.println("6. Panel de Administración de Emergencias (Aprobar/Rechazar)");
        System.out.println("7. Cerrar Sesión");
        System.out.print("Selecciona una opción: ");

        String input = scanner.nextLine();
        switch (input) {
            case "1" -> handleTripSimulationMenu();
            case "2" -> handleRewardStore();
            case "3" -> handleMyCoupons();
            case "4" -> handleEmergencyRequest();
            case "5" -> handleLeaderboard();
            case "6" -> handleAdminEmergencyPanel();
            case "7" -> {
                currentUser = null;
                System.out.println("\nSesión cerrada.");
            }
            default -> System.out.println("Opción inválida.");
        }
        return false;
    }

    private void handleTripSimulationMenu() {
        System.out.println("\n--- SELECCIÓN DE ESCENARIO DE CONDUCCIÓN ---");
        System.out.println("1. Conducción Prudente y Limpia (Suma Green Points)");
        System.out.println("2. Conducción Agresiva e Imprudente (Suma Red Points y Resta Balance)");
        System.out.println("3. Intento de Fraude con GPS Falso (Activa Anti-Trampas y Bloqueo)");
        System.out.print("Elige un escenario para simular: ");

        String choice = scanner.nextLine();
        RealtimeTripSimulator simulator = new RealtimeTripSimulator(engine);

        switch (choice) {
            case "1" -> simulator.runSimulationScenario(currentUser, 1);
            case "2" -> simulator.runSimulationScenario(currentUser, 2);
            case "3" -> simulator.runSimulationScenario(currentUser, 3);
            default -> System.out.println("Opción no válida.");
        }

        // Recargar perfil del usuario desde DB
        currentUser = engine.getUserRepository().findById(currentUser.getId()).orElse(currentUser);
    }

    private void handleRewardStore() {
        System.out.println("\n--- CATÁLOGO DE RECOMPENSAS Y DESCUENTOS ---");
        List<RewardOffer> offers = engine.getRewardRepository().findAll();
        for (int i = 0; i < offers.size(); i++) {
            RewardOffer o = offers.get(i);
            System.out.printf("%d. [%s] %s - %s | Requiere: %d GP | Descuento: %.0f%% (Máx: $%s)\n",
                    (i + 1), o.getFuelType(), o.getTitle(), o.getPartnerName(),
                    o.getRequiredGreenPoints(), o.getDiscountPercentage(), o.getMaxAmountDiscount());
        }
        System.out.print("Ingresa el número de recompensa a canjear (0 para cancelar): ");
        try {
            int index = Integer.parseInt(scanner.nextLine()) - 1;
            if (index >= 0 && index < offers.size()) {
                RewardOffer selected = offers.get(index);
                RedemptionCoupon coupon = engine.redeemReward(currentUser.getId(), selected.getId());
                System.out.println("\n[CANJE EXITOSO] ¡Cupón Generado!");
                System.out.println("Código de Descuento: " + coupon.getCouponCode());
                System.out.println("Presenta este código en la estación de servicio.");
            }
        } catch (Exception e) {
            System.out.println("\n[ERROR DE CANJE] " + e.getMessage());
        }
        currentUser = engine.getUserRepository().findById(currentUser.getId()).orElse(currentUser);
    }

    private void handleMyCoupons() {
        System.out.println("\n--- MIS CUPONES DE DESCUENTO ---");
        List<RedemptionCoupon> coupons = engine.getRewardRepository().findCouponsByUserId(currentUser.getId());
        if (coupons.isEmpty()) {
            System.out.println("No has canjeado ningún cupón aún.");
        } else {
            for (RedemptionCoupon c : coupons) {
                System.out.printf("Código: %s | Canjeado: %s | Usado: %s\n",
                        c.getCouponCode(), c.getRedeemedAt(), c.isUsed() ? "SÍ" : "NO");
            }
        }
    }

    private void handleEmergencyRequest() {
        System.out.println("\n--- SOLICITUD DE EXCEPCIÓN POR EMERGENCIA ---");
        System.out.print("Ingresa el ID del viaje a revisar: ");
        String tripId = scanner.nextLine();
        System.out.print("Motivo de la emergencia (ej. Traslado al hospital): ");
        String reason = scanner.nextLine();
        System.out.print("Descripción de evidencia (ej. Comprobante de admisión médica): ");
        String proof = scanner.nextLine();

        try {
            EmergencyWaiverRequest req = engine.submitEmergencyWaiver(currentUser.getId(), tripId, reason, proof);
            System.out.println("\n[SOLICITUD REGISTRADA] Queda en revisión por el equipo de soporte. ID: " + req.getId());
        } catch (Exception e) {
            System.out.println("\n[ERROR] " + e.getMessage());
        }
    }

    private void handleLeaderboard() {
        System.out.println("\n--- TABLA DE CLASIFICACIÓN DE CONDUCTORES (TOP DRIVERS) ---");
        List<User> topUsers = engine.getUserRepository().findAllOrderByGreenPointsDesc();
        for (int i = 0; i < topUsers.size(); i++) {
            User u = topUsers.get(i);
            System.out.printf("%d. %s (@%s) - %d Green Points | Rango: %s\n",
                    (i + 1), u.getFullName(), u.getUsername(), u.getGreenPoints(), u.getCurrentRank());
        }
    }

    private void handleAdminEmergencyPanel() {
        System.out.println("\n--- PANEL ADMIN: REVISIÓN DE EMERGENCIAS PENDIENTES ---");
        List<EmergencyWaiverRequest> pending = engine.getEmergencyRepository().findPendingRequests();
        if (pending.isEmpty()) {
            System.out.println("No hay solicitudes de emergencia pendientes de revisión.");
            return;
        }

        for (EmergencyWaiverRequest req : pending) {
            System.out.printf("\nSolicitud ID: %s | Usuario: %s | Viaje: %s\nMotivo: %s\nEvidencia: %s\n",
                    req.getId(), req.getUserId(), req.getTripId(), req.getReason(), req.getProofDescription());
            System.out.print("¿Aprobar excepción y condonar Red Points? (S/N): ");
            String ans = scanner.nextLine();
            if (ans.equalsIgnoreCase("S")) {
                engine.processEmergencyReview(req.getId(), true);
                System.out.println("Solicitud APROBADA. Red Points condonados.");
            } else {
                engine.processEmergencyReview(req.getId(), false);
                System.out.println("Solicitud RECHAZADA.");
            }
        }
    }
}