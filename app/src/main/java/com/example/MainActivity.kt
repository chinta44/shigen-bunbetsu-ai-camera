package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.example.data.reminder.CollectionReminderScheduler
import com.example.widget.NextCollectionWidgetProvider
import com.example.widget.WidgetUpdateScheduler
import com.example.ui.screens.MainScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.GarbageViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: GarbageViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Schedule the daily collection-eve reminder check (~19:00)
        CollectionReminderScheduler.schedule(this)
        // Schedule the daily home-screen widget refresh and refresh it now
        WidgetUpdateScheduler.schedule(this)
        NextCollectionWidgetProvider.refreshAsync(this)
        enableEdgeToEdge()
        setContent {
            MyApplicationTheme {
                MainScreen(viewModel = viewModel)
            }
        }
    }
}

@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(text = "Hello $name!", modifier = modifier)
}
