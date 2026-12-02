package mct.gui.pages

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import kotlinx.serialization.Serializable
import mct.gui.state.ProjectController

@Serializable
private data class ProjectKey(val directory: String) : NavKey

@Serializable
private data object ProjectListKey : NavKey

/** The workspace covers the overview; the stack follows [ProjectController.opened], the single source of truth. */
@Composable
fun ProjectNavigationHost(
    controller: ProjectController,
    isRunning: Boolean,
    modifier: Modifier = Modifier,
) {
    val openedDirectory = controller.opened?.directory
    // `NavDisplay` requires a non-empty stack, so the overview stays the base.
    val backStack = remember { mutableStateListOf<NavKey>(ProjectListKey) }

    LaunchedEffect(openedDirectory) {
        val key = openedDirectory?.let(::ProjectKey)
        val current = backStack.getOrNull(1)
        when {
            key == null && current != null -> backStack.removeAt(1)
            key != null && current != key -> {
                if (current != null) backStack.removeAt(1)
                backStack.add(key)
            }
        }
    }

    NavDisplay(
        backStack = backStack,
        modifier = modifier,
        onBack = { controller.close() },
        entryProvider = entryProvider {
            entry(key = ProjectListKey) {
                ProjectOverviewPage(controller, isRunning)
            }
            entry<ProjectKey> { key ->
                // The stack pops asynchronously, so render from the controller or a closing project draws over the overview.
                val project = controller.opened
                if (project != null && project.directory == key.directory) {
                    ProjectWorkspacePage(controller, project, isRunning)
                }
            }
        },
    )

    // A dialog is not a destination: keep it a sibling of NavDisplay so it floats over the whole tab.
    if (controller.isInitDialogVisible) {
        ProjectInitDialog(
            controller = controller,
            isRunning = isRunning,
            onDismiss = controller::hideInitDialog,
        )
    }
}
