package dev.netrunners.visionone.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.netrunners.visionone.R

private enum class Place(val title: String, @param:DrawableRes val icon: Int, val address: String) {
    Instagram("Instagram", R.drawable.ic_instagram, "https://www.instagram.com/netrunners_dev/"),
    X("X", R.drawable.ic_x, "https://x.com/netrunners_dev"),
    GitHub("GitHub", R.drawable.ic_github, "https://github.com/netrunners-dev"),
    Mail("Email", R.drawable.ic_mail, "mailto:netrunners.work@gmail.com"),
}

@Composable
fun CreatorsPage() = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 25.dp),
    Arrangement.SpaceBetween,
    Alignment.CenterHorizontally,
) {
    val context = LocalContext.current
    PageTitle(stringResource(R.string.creators))
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Image(painterResource(R.drawable.logo_netrunners), "Netrunners", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            for (place in Place.entries) {
                Box(
                    Modifier
                        .size(70.dp)
                        .shadow(3.dp, CircleShape)
                        .background(White, CircleShape)
                        .clip(CircleShape)
                        .clickable { context.open(place.address) },
                    Alignment.Center,
                ) { Glyph(place.icon, place.title, Modifier.size(40.dp), Red) }
            }
        }
    }
    Column(Modifier.padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.made_by), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.size(6.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(Ink)) { append("Net") }
                append("runners, 2023–2026")
            },
            style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
        )
    }
}

private fun Context.open(address: String) = try {
    startActivity(Intent(if (address.startsWith("mailto:")) Intent.ACTION_SENDTO else Intent.ACTION_VIEW, address.toUri()))
} catch (_: ActivityNotFoundException) {
    // No browser or mail app. There is nothing to open the address with.
}
