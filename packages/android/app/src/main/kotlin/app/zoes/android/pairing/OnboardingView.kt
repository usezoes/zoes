package app.zoes.android.pairing

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionSize
import app.zoes.android.design.DitherBackground
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Motion
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberHaptics
import app.zoes.domain.Dither
import app.zoes.domain.OnboardingPager
import app.zoes.domain.OnboardingSlide
import kotlinx.coroutines.launch

/** The box every slide's art is drawn in. */
val ArtWidth = 393.dp
val ArtHeight = 412.dp

private const val PAGE_MS = 480
private const val DOTS_MS = 420

@Composable
fun OnboardingView(onPair: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val still = reduceMotion()
    var slide by rememberSaveable { mutableStateOf(OnboardingSlide.AGENTS) }
    val position = remember { Animatable(slide.ordinal.toFloat()) }
    val scope = rememberCoroutineScope()
    var dragged by remember { mutableFloatStateOf(0f) }
    var pageWidth by remember { mutableFloatStateOf(1f) }
    // Lets go of any drag and glides on from where the finger left the page.
    fun turn(next: OnboardingPager) {
        slide = next.slide
        scope.launch { position.animateTo(next.slide.ordinal.toFloat(), tween(if (still) 10 else PAGE_MS, easing = Motion.Push)) }
    }
    val pager = OnboardingPager(slide)
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val dp = LocalDensity.current.density

    Box(Modifier.fillMaxSize().background(colors.bg)) {
        DitherBackground(Dither.onboarding(colors.dark), Modifier.fillMaxWidth().height(540.dp).alpha(0.6f))
        Column(
            Modifier.fillMaxSize().padding(top = max(top, 96.dp), bottom = max(bottom, 34.dp)),
            Arrangement.spacedBy(24.dp),
            Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth().clipToBounds()
                    .draggable(
                        rememberDraggableState { delta ->
                            dragged += delta
                            scope.launch { position.snapTo(position.value - delta / pageWidth) }
                        },
                        Orientation.Horizontal,
                        onDragStarted = { dragged = 0f },
                        onDragStopped = { turn(OnboardingPager(slide).settle(dragged / dp)) },
                    )
                    .pointerInput(Unit) { detectTapGestures { OnboardingPager(slide).let { if (!it.isLast) turn(it.advance()) } } },
            ) {
                pageWidth = constraints.maxWidth.toFloat()
                OnboardingSlide.entries.forEach { page ->
                    Page(
                        page, live = page == slide,
                        Modifier.fillMaxSize().graphicsLayer { translationX = (page.ordinal - position.value) * size.width }
                            .then(if (page != slide) Modifier.clearAndSetSemantics {} else Modifier),
                    )
                }
            }
            Footer(pager, onSlide = { turn(pager.go(it)) }, onNext = {
                haptics.tap()
                if (pager.isLast) onPair() else turn(pager.advance())
            })
        }
        val skip by animateFloatAsState(if (pager.isLast) 0f else 1f, Motion.easeOut(250), label = "skip")
        Box(
            Modifier.align(Alignment.TopEnd).padding(top = max(top, 52.dp), end = 8.dp).alpha(skip).height(HitTarget)
                .fades(!pager.isLast) { turn(pager.skip()) }.padding(horizontal = 10.dp)
                .then(if (pager.isLast) Modifier.clearAndSetSemantics {} else Modifier),
            contentAlignment = Alignment.Center,
        ) { Text("Skip", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.text2) }
    }
}

@Composable
private fun Page(slide: OnboardingSlide, live: Boolean, modifier: Modifier) {
    val colors = Zoes.colors
    Column(modifier, Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        // The art takes the room the words leave, shrinking on a short screen and gone when too little is left.
        BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth().height(ArtHeight).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            val scale = minOf(1f, maxHeight / ArtHeight, maxWidth / ArtWidth)
            val density = LocalDensity.current.density
            // Art is a picture: text in it keeps its size whatever the font scale, or the chips collide.
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1f)) {
                Box(
                    Modifier.wrapContentSize(unbounded = true).size(ArtWidth, ArtHeight).graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        alpha = if (scale < 0.4f) 0f else 1f
                    },
                ) {
                    when (slide) {
                        OnboardingSlide.AGENTS -> OnboardingAgentsArt(live)
                        OnboardingSlide.NEEDS_YOU -> OnboardingNeedsYouArt(live)
                        OnboardingSlide.ANSWER -> OnboardingAnswerArt(live)
                        OnboardingSlide.PRIVATE_LINK -> OnboardingLinkArt(live)
                    }
                }
            }
        }
        Column(
            Modifier.padding(horizontal = 32.dp).widthIn(max = 340.dp)
                .semantics(mergeDescendants = true) { stateDescription = "${slide.ordinal + 1} of ${OnboardingSlide.entries.size}" },
            Arrangement.spacedBy(10.dp),
            Alignment.CenterHorizontally,
        ) {
            Text(
                slide.title, fontSize = 28.sp, lineHeight = 33.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.42).sp,
                color = colors.text, textAlign = TextAlign.Center,
            )
            Text(slide.detail, fontSize = 16.sp, lineHeight = 22.sp, color = colors.text2, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 310.dp))
        }
    }
}

@Composable
private fun Footer(pager: OnboardingPager, onSlide: (OnboardingSlide) -> Unit, onNext: () -> Unit) {
    val colors = Zoes.colors
    Column(Modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.padding(bottom = 22.dp).clearAndSetSemantics {}) {
            OnboardingSlide.entries.forEach { slide ->
                val on = slide == pager.slide
                val width by animateDpAsState(if (on) 18.dp else 6.dp, tween(DOTS_MS, easing = Motion.Push), label = "dot")
                val fill by animateColorAsState(if (on) colors.text else colors.text.copy(alpha = 0.18f), tween(DOTS_MS, easing = Motion.Push), label = "dot fill")
                Box(Modifier.pointerInput(Unit) { detectTapGestures { onSlide(slide) } }.padding(horizontal = 3.dp).width(width).height(6.dp).background(fill, CircleShape))
            }
        }
        ActionButton(pager.primaryTitle, onNext, Modifier.fillMaxWidth(), size = ActionSize.Large)
        val last by animateFloatAsState(if (pager.isLast) 1f else 0f, tween(DOTS_MS, easing = Motion.Push), label = "last")
        Box(
            Modifier.padding(top = 12.dp).height(20.dp).alpha(last).then(if (pager.isLast) Modifier else Modifier.clearAndSetSemantics {}),
            contentAlignment = Alignment.Center,
        ) { if (pager.isLast || last > 0f) GetTailscale() }
    }
}
