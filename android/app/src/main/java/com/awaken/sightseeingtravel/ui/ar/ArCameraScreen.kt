package com.awaken.sightseeingtravel.ui.ar

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import com.awaken.sightseeingtravel.core.model.ArInfoCardDto
import com.awaken.sightseeingtravel.core.model.CommunityPhotoDto
import com.awaken.sightseeingtravel.core.model.PoiArContextDto
import com.awaken.sightseeingtravel.core.sensor.DeviceSpatialPose
import com.awaken.sightseeingtravel.core.sensor.LocationAndOrientationTracker
import com.awaken.sightseeingtravel.ui.BrandColors
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.TrackingFailureReason
import android.os.SystemClock
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import io.github.sceneview.ar.ARScene
import io.github.sceneview.ar.node.AnchorNode
import io.github.sceneview.node.ImageNode
import io.github.sceneview.node.ModelNode
import io.github.sceneview.model.ModelInstance
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberMaterialLoader
import io.github.sceneview.rememberNodes
import io.github.sceneview.rememberOnGestureListener
import io.github.sceneview.math.Size
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.atan2
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val EARTH_RADIUS_METERS = 6_371_000.0

/**
 * Spatial AR Camera Screen combining:
 * ARCore camera tracking with GPS-derived world anchors for info cards and community photos.
 * Each marker is a textured 3D plane anchored for the lifetime of the current AR session.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArCameraScreen(
    arContext: PoiArContextDto,
    spatialPose: DeviceSpatialPose,
    currentUserId: String?,
    selectedLanguage: String,
    onOpenSelfieCamera: () -> Unit,
    onToggleLikePhoto: (String) -> Unit,
    onReportPhoto: (String, String) -> Unit,
    onDeleteOwnPhoto: (String) -> Unit,
    onCloseAr: () -> Unit
) {
    val context = LocalContext.current
    val isEn = selectedLanguage.equals("en", ignoreCase = true)

    var selectedArCard by remember { mutableStateOf<ArInfoCardDto?>(null) }
    var showArContent by remember { mutableStateOf(false) }
    var selectedCommunityPhoto by remember { mutableStateOf<CommunityPhotoDto?>(null) }
    var fullScreenPhoto by remember { mutableStateOf<CommunityPhotoDto?>(null) }
    var showReportDialogForPhotoId by remember { mutableStateOf<String?>(null) }
    var reportReasonInput by remember { mutableStateOf("") }
    var arSessionError by remember { mutableStateOf<String?>(null) }
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val materialLoader = rememberMaterialLoader(engine)
    val childNodes = rememberNodes()
    val billboardNodes = remember(arContext.poiId) { mutableMapOf<String, ImageNode>() }
    val installedTargets = remember(arContext.poiId) { mutableMapOf<String, AnchorNode>() }
    val installedModels = remember(arContext.poiId) { mutableSetOf<String>() }
    val modelNodes = remember(arContext.poiId) { mutableMapOf<String, ModelNode>() }
    val failedTargets = remember(arContext.poiId) { mutableSetOf<String>() }
    var activeSession by remember(arContext.poiId) { mutableStateOf<Session?>(null) }
    var alignment by remember(arContext.poiId) { mutableStateOf<ArWorldAlignment?>(null) }
    var arStatus by remember { mutableStateOf(ArCameraStatus.Starting) }
    var stableSinceMillis by remember { mutableLongStateOf(0L) }
    var alignmentHeading by remember { mutableFloatStateOf(0f) }
    var photoBitmaps by remember { mutableStateOf<Map<String, Bitmap>>(emptyMap()) }
    val cardModelInstances = remember { mutableStateMapOf<String, ModelInstance>() }
    val imageLoader = remember(context) { context.imageLoader }

    var radarTargets by remember { mutableStateOf<List<ArRadarTarget>>(emptyList()) }
    var lastRadarUpdateMillis by remember { mutableLongStateOf(0L) }
    val hasUsableGps = spatialPose.hasFreshGpsFix &&
        !spatialPose.isSimulatedLocation && spatialPose.accuracyMeters <= 50f
    val distanceToPoiMeters = LocationAndOrientationTracker.calculateDistanceMeters(
        spatialPose.latitude,
        spatialPose.longitude,
        arContext.latitude,
        arContext.longitude
    )
    val isWithinPoiZone = hasUsableGps &&
        distanceToPoiMeters <= arContext.activationRadiusMeters + 20.0
    val top10Photos = remember(arContext.highlightedCommunityPhotos) {
        arContext.highlightedCommunityPhotos.take(10)
    }
    val activeTargetIds = remember(arContext.arInfoCards, top10Photos) {
        buildSet {
            arContext.arInfoCards.forEach { add("card:${it.id}") }
            top10Photos.forEach { add("photo:${it.id}") }
        }
    }

    LaunchedEffect(top10Photos) {
        photoBitmaps = emptyMap()
        coroutineScope {
            top10Photos.forEach { photo ->
                launch {
                    val bitmap = try {
                        val request = ImageRequest.Builder(context)
                            .data(photo.thumbnailUrl ?: photo.imageUrl)
                            .size(640, 480)
                            .allowHardware(false)
                            .build()
                        val result = imageLoader.execute(request)
                        result.drawable?.toBitmap(config = Bitmap.Config.ARGB_8888)?.let { source ->
                            createSpatialPhotoBitmap(
                                source,
                                photo.caption,
                                photo.highlightRank ?: (top10Photos.indexOf(photo) + 1)
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (bitmap != null) {
                        photoBitmaps = photoBitmaps + (photo.id to bitmap)
                    }
                }
            }
        }
    }

    val spatialCardBitmaps = remember(arContext.arInfoCards, isEn) {
        arContext.arInfoCards.associate { it.id to createSpatialInfoCardBitmap(it, isEn) }
    }

    LaunchedEffect(arContext.arInfoCards.map { it.id to it.modelUrl }) {
        cardModelInstances.clear()
        coroutineScope {
            arContext.arInfoCards.forEach { card ->
                val modelUrl = card.modelUrl?.takeIf(String::isNotBlank) ?: return@forEach
                launch {
                    try {
                        modelLoader.loadModelInstance(modelUrl)?.let { cardModelInstances[card.id] = it }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The illustrated card remains available when the model cannot load.
                    }
                }
            }
        }
    }

    fun removeTarget(id: String) {
        billboardNodes.remove(id)
        billboardNodes.remove("$id:label")
        installedModels.remove(id)
        installedTargets.remove(id)?.let { node ->
            modelNodes[id]?.let(node::removeChildNode)
            childNodes.remove(node)
            node.destroy()
        }
    }

    fun resetAlignment() {
        installedTargets.keys.toList().forEach(::removeTarget)
        failedTargets.clear()
        alignment = null
        stableSinceMillis = 0L
        radarTargets = emptyList()
        arStatus = ArCameraStatus.Starting
    }

    fun addSpatialTarget(session: Session, reference: ArWorldAlignment, target: SpatialArImageTarget) {
        val existingAnchor = installedTargets[target.id]
        val anchorNode = existingAnchor ?: AnchorNode(
            engine, session.createAnchor(reference.anchorPose(target.latitude, target.longitude, target.elevationMeters))
        ).apply {
            isTouchable = false
            isPositionEditable = false
        }
        try {
            val spatialNode = target.modelInstance?.let { modelInstance ->
                modelNodes.getOrPut(target.id) {
                    ModelNode(
                        modelInstance = modelInstance,
                        scaleToUnits = 1.2f * target.scaleFactor,
                        centerOrigin = Position(y = -0.5f)
                    )
                }
            } ?: target.bitmap?.let { bitmap ->
                val width = target.widthMeters * target.scaleFactor
                ImageNode(
                    materialLoader = materialLoader,
                    bitmap = bitmap,
                    size = Size(width, (width * bitmap.height / bitmap.width).coerceIn(0.15f, 3f))
                )
            } ?: error("Missing AR content")

            val labelNode = if (target.modelInstance != null && !target.label.isNullOrBlank()) {
                ImageNode(
                    materialLoader = materialLoader,
                    bitmap = createSpatialModelLabelBitmap(target.label),
                    size = Size(1.5f, 0.28f)
                ).apply {
                    position = Position(y = 1.45f * target.scaleFactor)
                    isTouchable = false
                }
            } else null

            // Replace the card artwork in place once its 3D model finishes loading.
            anchorNode.childNodes.toList().forEach { node ->
                anchorNode.removeChildNode(node)
                node.destroy()
            }
            billboardNodes.remove(target.id)
            spatialNode.name = target.id
            spatialNode.isTouchable = true
            anchorNode.addChildNode(spatialNode)
            if (target.modelInstance != null) {
                spatialNode.worldRotation = Rotation(y = reference.modelYawDegrees(target.modelRotationDegrees))
                installedModels.add(target.id)
            }
            if (spatialNode is ImageNode) billboardNodes[target.id] = spatialNode
            if (labelNode != null) {
                anchorNode.addChildNode(labelNode)
                billboardNodes["${target.id}:label"] = labelNode
            }
            if (existingAnchor == null) {
                installedTargets[target.id] = anchorNode
                childNodes.add(anchorNode)
            }
        } catch (error: Exception) {
            if (existingAnchor == null) anchorNode.destroy()
            throw error
        }
    }

    LaunchedEffect(activeTargetIds) {
        installedTargets.keys.filterNot { it in activeTargetIds }.forEach(::removeTarget)
        modelNodes.keys.filterNot { it in activeTargetIds }.forEach { id ->
            modelNodes.remove(id)?.destroy()
        }
        failedTargets.retainAll(activeTargetIds)
        radarTargets = emptyList()
        lastRadarUpdateMillis = 0L
        if (selectedCommunityPhoto?.id?.let { "photo:$it" !in activeTargetIds } == true) {
            selectedCommunityPhoto = null
        }
        if (fullScreenPhoto?.id?.let { "photo:$it" !in activeTargetIds } == true) {
            fullScreenPhoto = null
        }
    }

    LaunchedEffect(isWithinPoiZone) {
        if (!isWithinPoiZone) {
            showArContent = false
            selectedArCard = null
            selectedCommunityPhoto = null
        }
    }

    BackHandler(enabled = fullScreenPhoto != null) {
        fullScreenPhoto = null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BrandColors.PrimaryDeep)
    ) {
        ARScene(
            modifier = Modifier.fillMaxSize(),
            engine = engine,
            modelLoader = modelLoader,
            materialLoader = materialLoader,
            childNodes = childNodes,
            planeRenderer = false,
            onSessionFailed = { error -> arSessionError = error.localizedMessage ?: error.javaClass.simpleName },
            onSessionUpdated = update@{ session, frame ->
                if (arSessionError != null) arSessionError = null
                if (activeSession !== session) {
                    resetAlignment()
                    activeSession = session
                }
                val camera = frame.camera
                val tracking = camera.trackingState == TrackingState.TRACKING
                val heading = spatialPose.trueCameraHeadingDegrees
                var reference = alignment
                val nowMillis = SystemClock.elapsedRealtime()
                val status = when {
                    !hasUsableGps -> ArCameraStatus.Location
                    !isWithinPoiZone -> ArCameraStatus.Outside
                    !tracking -> camera.trackingFailureReason.toArCameraStatus()
                    reference != null -> ArCameraStatus.Ready
                    !spatialPose.hasArLocationFix -> ArCameraStatus.Location
                    heading == null -> ArCameraStatus.Heading
                    else -> {
                        val candidate = ArWorldAlignment.fromCamera(camera.pose, spatialPose.latitude, spatialPose.longitude, heading)
                        if (candidate == null) {
                            stableSinceMillis = 0L
                            ArCameraStatus.Heading
                        } else {
                            if (stableSinceMillis == 0L ||
                                kotlin.math.abs(LocationAndOrientationTracker.signedAngleDeltaDegrees(alignmentHeading, heading)) > 8f
                            ) {
                                alignmentHeading = heading
                                stableSinceMillis = nowMillis
                            }
                            if (nowMillis - stableSinceMillis >= 900L) {
                                reference = candidate
                                alignment = candidate
                                ArCameraStatus.Ready
                            } else ArCameraStatus.Aligning
                        }
                    }
                }
                arStatus = status
                if (status != ArCameraStatus.Ready) {
                    if (status != ArCameraStatus.Aligning) stableSinceMillis = 0L
                    installedTargets.values.forEach { it.isVisible = false }
                    radarTargets = emptyList()
                    return@update
                }
                val worldReference = reference ?: return@update
                installedTargets.values.forEach { it.isVisible = true }

                arContext.arInfoCards.forEach { card ->
                    val key = "card:${card.id}"
                    val model = cardModelInstances[card.id]
                    val replacingCard = key in installedTargets && model != null && key !in installedModels
                    if ((key in installedTargets && !replacingCard) || key in failedTargets) return@forEach
                    val (latitude, longitude) = destinationCoordinate(
                        arContext.latitude, arContext.longitude,
                        card.azimuthDegrees.toDouble(), card.anchorDistanceMeters.toDouble()
                    )
                    runCatching {
                        addSpatialTarget(session, worldReference, SpatialArImageTarget(
                            key, latitude, longitude, card.elevationMeters, 0.88f,
                            bitmap = spatialCardBitmaps[card.id],
                            modelInstance = model,
                            label = card.title,
                            modelRotationDegrees = card.modelRotationDegrees,
                            scaleFactor = card.scaleFactor
                        ))
                    }.onFailure { failedTargets.add(key) }
                }

                top10Photos.forEachIndexed { index, photo ->
                    val key = "photo:${photo.id}"
                    val bitmap = photoBitmaps[photo.id] ?: return@forEachIndexed
                    if (key in installedTargets || key in failedTargets) return@forEachIndexed
                    val hasSavedCoordinates = photo.capturedLatitude in -90.0..90.0 &&
                        photo.capturedLongitude in -180.0..180.0 &&
                        (photo.capturedLatitude != 0.0 || photo.capturedLongitude != 0.0)
                    val (latitude, longitude) = if (hasSavedCoordinates) {
                        photo.capturedLatitude to photo.capturedLongitude
                    } else {
                        val bearing = photo.azimuthDegrees ?: return@forEachIndexed
                        destinationCoordinate(arContext.latitude, arContext.longitude, bearing.toDouble(), 7.5 + (index % 3) * 1.5)
                    }
                    runCatching {
                        addSpatialTarget(session, worldReference, SpatialArImageTarget(
                            key, latitude, longitude, photo.elevationMeters, 0.82f, bitmap,
                            scaleFactor = photo.scaleFactor
                        ))
                    }.onFailure { failedTargets.add(key) }
                }

                val cameraTranslation = camera.pose.translation
                if (nowMillis - lastRadarUpdateMillis >= 160L) {
                    lastRadarUpdateMillis = nowMillis
                    val forward = camera.pose.rotateVector(floatArrayOf(0f, 0f, -1f))
                    val length = kotlin.math.hypot(forward[0], forward[2])
                    radarTargets = if (length < 0.5f) emptyList() else installedTargets.mapNotNull { (id, node) ->
                        if (node.trackingState != TrackingState.TRACKING) return@mapNotNull null
                        val position = node.worldPosition
                        val deltaX = position.x - cameraTranslation[0]
                        val deltaZ = position.z - cameraTranslation[2]
                        val right = (-forward[2] * deltaX + forward[0] * deltaZ) / length
                        val front = (forward[0] * deltaX + forward[2] * deltaZ) / length
                        val divisor = maxOf(30f, kotlin.math.hypot(right, front))
                        ArRadarTarget(right / divisor, -front / divisor, id.startsWith("photo:"))
                    }
                }
                billboardNodes.values.forEach { imageNode ->
                    val imagePosition = imageNode.worldPosition
                    val deltaX = cameraTranslation[0] - imagePosition.x
                    val deltaZ = cameraTranslation[2] - imagePosition.z
                    if (deltaX * deltaX + deltaZ * deltaZ > 0.04f) {
                        imageNode.worldRotation = Rotation(
                            y = Math.toDegrees(atan2(deltaX.toDouble(), deltaZ.toDouble())).toFloat()
                        )
                    }
                }
            },
            onGestureListener = rememberOnGestureListener(
                onSingleTapConfirmed = { _, node ->
                    if (arStatus != ArCameraStatus.Ready) return@rememberOnGestureListener
                    when {
                        node?.name?.startsWith("card:") == true -> {
                            val id = node.name!!.removePrefix("card:")
                            selectedArCard = arContext.arInfoCards.firstOrNull { it.id == id }
                        }
                        node?.name?.startsWith("photo:") == true -> {
                            val id = node.name!!.removePrefix("photo:")
                            selectedCommunityPhoto = top10Photos.firstOrNull { it.id == id }
                        }
                    }
                }
            )
        )

        // Subtle vignette for HUD readability
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.55f),
                            Color.Transparent,
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.72f)
                        )
                    )
                )
        )

        // Top Spatial HUD Header + 360° Radar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Surface(
                        color = BrandColors.CameraPanel,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(
                                text = arContext.title,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (isEn) {
                                    "${arContext.arInfoCards.size} stories · ${top10Photos.size} photos"
                                } else {
                                    "${arContext.arInfoCards.size} thuyết minh · ${top10Photos.size} ảnh"
                                },
                                color = BrandColors.Cream,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                if (alignment != null && isWithinPoiZone) {
                    Spacer(modifier = Modifier.width(10.dp))
                    SpatialRadarHud(isEn) { radarTargets }
                }
                Spacer(modifier = Modifier.width(10.dp))

                IconButton(
                    onClick = onCloseAr,
                    modifier = Modifier
                        .size(48.dp)
                        .background(BrandColors.CameraPanel, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = if (isEn) "Close AR" else "Đóng AR",
                        tint = Color.White
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val ready = arStatus == ArCameraStatus.Ready && arSessionError == null
            val radiusMeters = (arContext.activationRadiusMeters + 20).roundToInt()
            val guidance = if (arStatus == ArCameraStatus.Outside && distanceToPoiMeters.isFinite()) {
                val distance = distanceToPoiMeters.roundToInt()
                if (isEn) "You're $distance m away. Get within $radiusMeters m to view AR."
                else "Còn cách $distance m. Đến trong phạm vi $radiusMeters m để xem AR."
            } else {
                arStatus.message(isEn, radiusMeters)
            }
            Surface(
                color = BrandColors.CameraPanel,
                contentColor = BrandColors.Cream,
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = when {
                            arSessionError != null -> Icons.Default.Warning
                            ready -> Icons.Default.CheckCircle
                            else -> Icons.Default.CenterFocusStrong
                        },
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = arSessionError ?: guidance,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (isWithinPoiZone) {
                Surface(
                    color = BrandColors.CameraPanel,
                    contentColor = BrandColors.Cream,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FlowRow(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
                    ) {
                        if (arContext.arInfoCards.isNotEmpty() || top10Photos.isNotEmpty()) {
                            TextButton(
                                onClick = { showArContent = true },
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.textButtonColors(contentColor = BrandColors.Cream)
                            ) {
                                Text(if (isEn) "Contents" else "Nội dung")
                            }
                        }
                        if (alignment != null) {
                            TextButton(
                                onClick = { resetAlignment() },
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.textButtonColors(contentColor = BrandColors.Cream)
                            ) {
                                Text(if (isEn) "Realign" else "Căn lại")
                            }
                        }
                        Button(
                            onClick = onOpenSelfieCamera,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = BrandColors.Cream,
                                contentColor = BrandColors.PrimaryDeep
                            )
                        ) {
                            Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(if (isEn) "Take a selfie" else "Chụp selfie")
                        }
                    }
                }
            }
        }
    }

    if (showArContent && isWithinPoiZone) {
        AlertDialog(
            onDismissRequest = { showArContent = false },
            title = { Text(if (isEn) "At this place" else "Tại địa điểm này") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    items(arContext.arInfoCards, key = { "card:${it.id}" }) { card ->
                        ListItem(
                            headlineContent = { Text(card.title) },
                            leadingContent = { Icon(Icons.Default.AutoStories, contentDescription = null) },
                            modifier = Modifier.clickable {
                                showArContent = false
                                selectedArCard = card
                            }
                        )
                    }
                    items(top10Photos, key = { "photo:${it.id}" }) { photo ->
                        ListItem(
                            headlineContent = { Text(photo.caption?.takeIf(String::isNotBlank) ?: photo.authorDisplayName) },
                            leadingContent = { Icon(Icons.Default.Photo, contentDescription = null) },
                            modifier = Modifier.clickable {
                                showArContent = false
                                selectedCommunityPhoto = photo
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showArContent = false }) { Text(if (isEn) "Close" else "Đóng") }
            }
        )
    }

    // ========================================================================
    // DIALOG 1: INSPECT SPATIAL AR CULTURAL INFO CARD
    // ========================================================================
    selectedArCard?.let { card ->
        AlertDialog(
            onDismissRequest = { selectedArCard = null },
            confirmButton = {
                TextButton(onClick = { selectedArCard = null }) {
                    Text(if (isEn) "Close" else "Đóng")
                }
            },
            title = {
                Column {
                    Surface(
                        color = BrandColors.Terracotta.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "${card.badgeLabel} • ${card.azimuthDegrees.toInt()}°",
                            color = BrandColors.Cream,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = card.title, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    if (card.subtitle.isNotBlank()) {
                        Text(
                            text = card.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            text = {
                Text(
                    text = card.bodyText,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        )
    }

    // ========================================================================
    // DIALOG 2: INSPECT HIGHLIGHTED COMMUNITY PHOTO (LIKE / REPORT / DELETE OWN)
    // ========================================================================
    selectedCommunityPhoto?.let { photo ->
        Dialog(onDismissRequest = { selectedCommunityPhoto = null }) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(230.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.Black)
                    ) {
                        AsyncImage(
                            model = photo.imageUrl,
                            contentDescription = photo.caption,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable { fullScreenPhoto = photo }
                        )
                        Surface(
                            color = BrandColors.Cream,
                            shape = RoundedCornerShape(bottomEnd = 12.dp),
                            modifier = Modifier.align(Alignment.TopStart)
                        ) {
                            Text(
                                text = "TOP ${photo.highlightRank ?: 1} COMMUNITY PHOTO",
                                color = Color.Black,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = photo.caption ?: if (isEn) "Captured at POI" else "Khoảnh khắc tại điểm tham quan",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (isEn) {
                            "${formatCapturedDate(photo.createdAt)} • Azimuth ${photo.azimuthDegrees?.toInt() ?: "—"}°"
                        } else {
                            "Ngày chụp ${formatCapturedDate(photo.createdAt)} • Hướng ${photo.azimuthDegrees?.toInt() ?: "—"}°"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = {
                                onToggleLikePhoto(photo.id)
                                val nextLiked = !photo.isLikedByCurrentUser
                                val nextLikes = (photo.likeCount + if (nextLiked) 1 else -1).coerceAtLeast(0)
                                selectedCommunityPhoto = photo.copy(
                                    isLikedByCurrentUser = nextLiked,
                                    likeCount = nextLikes
                                )
                            }
                        ) {
                            Icon(
                                imageVector = if (photo.isLikedByCurrentUser) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = null,
                                tint = if (photo.isLikedByCurrentUser) BrandColors.Terracotta else LocalContentColor.current
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("${photo.likeCount}")
                        }

                        Row {
                            if (currentUserId != null && currentUserId == photo.authorId) {
                                IconButton(
                                    onClick = {
                                        onDeleteOwnPhoto(photo.id)
                                        selectedCommunityPhoto = null
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Delete own photo",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }

                            IconButton(
                                onClick = {
                                    showReportDialogForPhotoId = photo.id
                                    reportReasonInput = ""
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Flag,
                                    contentDescription = "Report photo",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            TextButton(onClick = { selectedCommunityPhoto = null }) {
                                Text(if (isEn) "Close" else "Đóng")
                            }
                        }
                    }
                }
            }
        }
    }

    fullScreenPhoto?.let { photo ->
        val swipeBackThresholdPx = with(LocalDensity.current) { 88.dp.toPx() }
        Dialog(
            onDismissRequest = { fullScreenPhoto = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(photo.id, swipeBackThresholdPx) {
                        var rightwardDrag = 0f
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { _, dragAmount ->
                                if (dragAmount > 0f) rightwardDrag += dragAmount
                            },
                            onDragEnd = {
                                if (rightwardDrag >= swipeBackThresholdPx) fullScreenPhoto = null
                                rightwardDrag = 0f
                            },
                            onDragCancel = { rightwardDrag = 0f }
                        )
                    }
            ) {
                AsyncImage(
                    model = photo.imageUrl,
                    contentDescription = photo.caption ?: if (isEn) "Full-screen community photo" else "Ảnh cộng đồng toàn màn hình",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
                IconButton(
                    onClick = { fullScreenPhoto = null },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(start = 12.dp, top = 8.dp)
                        .size(48.dp)
                        .background(Color.Black.copy(alpha = 0.58f), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowBack,
                        contentDescription = if (isEn) "Back" else "Quay lại",
                        tint = Color.White
                    )
                }
            }
        }
    }

    // ========================================================================
    // DIALOG 4: REPORT INAPPROPRIATE COMMUNITY PHOTO
    // ========================================================================
    showReportDialogForPhotoId?.let { targetPhotoId ->
        AlertDialog(
            onDismissRequest = { showReportDialogForPhotoId = null },
            title = { Text(if (isEn) "Report Community Photo" else "Báo cáo ảnh vi phạm") },
            text = {
                OutlinedTextField(
                    value = reportReasonInput,
                    onValueChange = { reportReasonInput = it },
                    label = { Text(if (isEn) "Reason for report" else "Lý do báo cáo") },
                    placeholder = { Text(if (isEn) "Spam, inappropriate, or off-topic" else "Spam, nội dung không phù hợp...") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onReportPhoto(
                            targetPhotoId,
                            reportReasonInput.ifBlank { "Inappropriate or unrelated content" }
                        )
                        showReportDialogForPhotoId = null
                        selectedCommunityPhoto = null
                    }
                ) {
                    Text(if (isEn) "Submit Report" else "Gửi báo cáo")
                }
            },
            dismissButton = {
                TextButton(onClick = { showReportDialogForPhotoId = null }) {
                    Text(if (isEn) "Cancel" else "Hủy")
                }
            }
        )
    }
}

private data class ArRadarTarget(val x: Float, val y: Float, val isPhoto: Boolean)

@Composable
private fun SpatialRadarHud(isEnglish: Boolean, targets: () -> List<ArRadarTarget>) {
    val radarLabel = if (isEnglish) "Radar of nearby AR items" else "Radar nội dung AR xung quanh"
    Canvas(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(BrandColors.CameraPanel)
            .border(1.dp, BrandColors.Cream.copy(alpha = 0.55f), CircleShape)
            .semantics { contentDescription = radarLabel }
    ) {
        val radius = size.minDimension / 2f
        val center = Offset(radius, radius)
        drawCircle(
            color = BrandColors.Cream.copy(alpha = 0.30f),
            radius = radius * 0.55f,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
        drawArc(
            color = BrandColors.Cream.copy(alpha = 0.17f),
            startAngle = -122f,
            sweepAngle = 64f,
            useCenter = true
        )
        targets().forEach { target ->
            drawCircle(
                color = if (target.isPhoto) Color(0xFFE98B71) else BrandColors.Cream,
                radius = 3.dp.toPx(),
                center = center + Offset(target.x * radius * 0.82f, target.y * radius * 0.82f)
            )
        }
        drawCircle(color = Color.White, radius = 2.dp.toPx(), center = center)
    }
}

private data class SpatialArImageTarget(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val elevationMeters: Float,
    val widthMeters: Float,
    val bitmap: Bitmap?,
    val modelInstance: ModelInstance? = null,
    val label: String? = null,
    val modelRotationDegrees: Float = 0f,
    val scaleFactor: Float = 1f
)

private fun createSpatialModelLabelBitmap(label: String): Bitmap {
    val bitmap = Bitmap.createBitmap(900, 168, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    canvas.drawRoundRect(
        RectF(8f, 8f, 892f, 160f),
        44f,
        44f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BrandColors.PrimaryDeep.copy(alpha = 0.88f).toArgb() }
    )
    canvas.drawRoundRect(
        RectF(10f, 10f, 890f, 158f),
        42f,
        42f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BrandColors.Cream.toArgb()
            style = Paint.Style.STROKE
            strokeWidth = 8f
        }
    )
    val safeLabel = label.trim().replace(Regex("\\s+"), " ").take(45)
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 68f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val textWidth = textPaint.measureText(safeLabel)
    if (textWidth > 800f) textPaint.textSize *= 800f / textWidth
    canvas.drawText(safeLabel, bitmap.width / 2f, 108f, textPaint)
    return bitmap
}

private fun createSpatialInfoCardBitmap(card: ArInfoCardDto, isEnglish: Boolean): Bitmap {
    val bitmap = Bitmap.createBitmap(1000, 620, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    val background = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BrandColors.PrimaryDeep.toArgb() }
    canvas.drawRoundRect(RectF(0f, 0f, 1000f, 620f), 48f, 48f, background)
    canvas.drawRoundRect(
        RectF(4f, 4f, 996f, 616f), 44f, 44f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 8f
            color = BrandColors.Cream.toArgb()
        }
    )
    canvas.drawRoundRect(
        RectF(40f, 34f, 400f, 104f), 20f, 20f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BrandColors.Terracotta.toArgb() }
    )
    val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 32f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText(if (isEnglish) "LOCAL STORY" else "CÂU CHUYỆN", 62f, 80f, badgePaint)

    val headingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 66f
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    drawWrappedText(canvas, card.title, 50f, 203f, 900f, headingPaint, 78f, 2)

    val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = BrandColors.Cream.copy(alpha = 0.92f).toArgb()
        textSize = 43f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    drawWrappedText(canvas, card.bodyText, 52f, 359f, 890f, bodyPaint, 59f, 3)
    return bitmap
}

private fun createSpatialPhotoBitmap(source: Bitmap, caption: String?, rank: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(900, 650, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap)
    canvas.drawRoundRect(
        RectF(0f, 0f, 900f, 650f), 36f, 36f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BrandColors.PrimaryDeep.toArgb() }
    )
    val imageBounds = RectF(24f, 24f, 876f, 510f)
    val scale = min(imageBounds.width() / source.width, imageBounds.height() / source.height)
    val width = source.width * scale
    val height = source.height * scale
    val destination = RectF(
        imageBounds.centerX() - width / 2f,
        imageBounds.centerY() - height / 2f,
        imageBounds.centerX() + width / 2f,
        imageBounds.centerY() + height / 2f
    )
    canvas.drawBitmap(source, null, destination, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    canvas.drawRoundRect(
        RectF(30f, 30f, 150f, 108f), 20f, 20f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BrandColors.Cream.toArgb() }
    )
    canvas.drawText(
        "#$rank", 52f, 82f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BrandColors.PrimaryDeep.toArgb()
            textSize = 40f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
    )
    canvas.drawRect(
        RectF(20f, 520f, 880f, 640f),
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BrandColors.PrimaryDeep.toArgb() }
    )
    if (!caption.isNullOrBlank()) {
        val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        drawWrappedText(canvas, caption, 42f, 572f, 810f, captionPaint, 40f, 2)
    }
    return bitmap
}

private fun drawWrappedText(
    canvas: AndroidCanvas,
    text: String,
    startX: Float,
    startY: Float,
    maxWidth: Float,
    paint: Paint,
    lineHeight: Float,
    maxLines: Int
) {
    var line = ""
    var lineNumber = 0
    text.trim().split(Regex("\\s+")).forEach { word ->
        val candidate = if (line.isEmpty()) word else "$line $word"
        if (line.isNotEmpty() && paint.measureText(candidate) > maxWidth) {
            if (lineNumber >= maxLines) return
            canvas.drawText(line, startX, startY + lineNumber * lineHeight, paint)
            lineNumber++
            line = word
        } else {
            line = candidate
        }
    }
    if (line.isNotEmpty() && lineNumber < maxLines) {
        canvas.drawText(line, startX, startY + lineNumber * lineHeight, paint)
    }
}

private fun destinationCoordinate(
    latitude: Double,
    longitude: Double,
    bearingDegrees: Double,
    distanceMeters: Double
): Pair<Double, Double> {
    val angularDistance = distanceMeters / EARTH_RADIUS_METERS
    val bearing = Math.toRadians(bearingDegrees)
    val lat1 = Math.toRadians(latitude)
    val lon1 = Math.toRadians(longitude)
    val lat2 = kotlin.math.asin(
        sin(lat1) * cos(angularDistance) + cos(lat1) * sin(angularDistance) * cos(bearing)
    )
    val lon2 = lon1 + kotlin.math.atan2(
        sin(bearing) * sin(angularDistance) * cos(lat1),
        cos(angularDistance) - sin(lat1) * sin(lat2)
    )
    return Math.toDegrees(lat2) to ((Math.toDegrees(lon2) + 540.0) % 360.0 - 180.0)
}

private enum class ArCameraStatus {
    Starting, Location, Outside, Heading, Aligning, Light, Motion, Features, Camera, Ready;

    fun message(isEnglish: Boolean, radiusMeters: Int): String = when (this) {
        Starting -> if (isEnglish) "Starting camera tracking…" else "Đang nhận diện không gian…"
        Location -> if (isEnglish) "Waiting for precise GPS. Move to open sky." else "Đang chờ GPS chính xác. Hãy đứng ở nơi thoáng."
        Outside -> if (isEnglish) "Get within $radiusMeters m to view AR." else "Đến trong phạm vi $radiusMeters m để xem AR."
        Heading -> if (isEnglish) "Hold the phone upright, away from metal, to align the compass." else "Giữ điện thoại thẳng và tránh vật kim loại để căn la bàn."
        Aligning -> if (isEnglish) "Hold steady to align the scene…" else "Giữ yên để căn vị trí AR…"
        Light -> if (isEnglish) "Move to a brighter area." else "Di chuyển đến nơi sáng hơn."
        Motion -> if (isEnglish) "Move the camera more slowly." else "Lia camera chậm hơn."
        Features -> if (isEnglish) "Point the camera at a surface with visible detail." else "Hướng camera vào bề mặt có nhiều chi tiết."
        Camera -> if (isEnglish) "Tracking paused. Check camera access." else "Camera đang tạm dừng. Hãy kiểm tra quyền truy cập."
        Ready -> if (isEnglish) "Pan slowly. Tap a story or photo to open it." else "Lia chậm. Chạm vào thuyết minh hoặc ảnh để mở."
    }
}

private fun TrackingFailureReason.toArCameraStatus(): ArCameraStatus = when (this) {
    TrackingFailureReason.INSUFFICIENT_LIGHT -> ArCameraStatus.Light
    TrackingFailureReason.EXCESSIVE_MOTION -> ArCameraStatus.Motion
    TrackingFailureReason.INSUFFICIENT_FEATURES -> ArCameraStatus.Features
    TrackingFailureReason.CAMERA_UNAVAILABLE, TrackingFailureReason.BAD_STATE -> ArCameraStatus.Camera
    else -> ArCameraStatus.Starting
}

private fun formatCapturedDate(timestamp: String): String {
    if (timestamp.isBlank()) return "—"
    val localDate = runCatching {
        OffsetDateTime.parse(timestamp).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate()
    }.getOrNull()
        ?: runCatching { Instant.parse(timestamp).atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(timestamp).toLocalDate() }.getOrNull()
        ?: runCatching { LocalDate.parse(timestamp.take(10)) }.getOrNull()
    return localDate?.format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)) ?: timestamp.take(10)
}
