package com.gentastic.isle.ui

import androidx.compose.foundation.layout.* 
import androidx.compose.material3.* 
import androidx.compose.runtime.* 
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.gentastic.isle.update.ReleaseInfo

/** Update banner shown in the Updates tab when a new release is available. */
@Composable
fun UpdateBanner(release: ReleaseInfo, onUpdate: () -> Unit) {
    Card(
        modifier = Modifier
            .padding(16.dp)
            .fillMaxWidth(),
        elevation = 4.dp,
        colors = CardDefaults.color(
            defaultColor = androidx.compose.ui.graphics.Color.Black,
            highColor = androidx.compose.ui.graphics.Color.Black,
            disabledColor = androidx.compose.ui.graphics.Color.Black
        )
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterStart
        ) {
            Text(
                text = "Isle $${release.version} available",
                style = MaterialTheme.typography.titleMedium,
                color = androidx.compose.ui.graphics.Color.White
            )
            Text(
                text = release.name ?: "",
                style = MaterialTheme.typography.body2,
                color = androidx.compose.ui.graphics.Color.LightGray,
                maxLines = 1,
                overflow = Overflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onUpdate,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                colors = ButtonDefaults.backgroundButton(
                    backgroundColor = androidx.compose.ui.graphics.Color.Blue
                )
            ) {
                Text(
                    text = "Update",
                    style = MaterialTheme.typography.button,
                    color = androidx.compose.ui.graphics.Color.White
                )
            }
        }
    }
}