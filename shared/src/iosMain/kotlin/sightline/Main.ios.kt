package sightline

import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import platform.UIKit.UIViewController
import sightline.ui.App

private val model by lazy { Model(CoroutineScope(SupervisorJob() + Dispatchers.Main)).also { runBlocking { it.begin() } } }

/** The whole app, for iosApp/App/App.swift. */
fun screens(): UIViewController = ComposeUIViewController { App(model) }
