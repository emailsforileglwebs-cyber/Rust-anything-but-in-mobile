package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.ProjectEntity
import com.example.data.model.ProjectFilter
import com.example.data.model.ProjectFormat
import com.example.data.model.ProjectSortOrder
import com.example.ui.components.BadgeTone
import com.example.ui.components.EditorialCard
import com.example.ui.components.EmptyWorkspacePrompt
import com.example.ui.components.StatusPill
import com.example.ui.components.formatByteSize

@Composable
fun ProjectsScreen(
  projects: List<ProjectEntity>,
  activeProjectId: String?,
  searchQuery: String,
  filter: ProjectFilter,
  sortOrder: ProjectSortOrder,
  onSearchChange: (String) -> Unit,
  onFilterChange: (ProjectFilter) -> Unit,
  onSortChange: (ProjectSortOrder) -> Unit,
  onImportClick: () -> Unit,
  onSelectProject: (String) -> Unit,
  onRenameProject: (String, String) -> Unit,
  onDuplicateProject: (String) -> Unit,
  onArchiveProject: (String, Boolean) -> Unit,
  onExportProject: (String) -> Unit,
  onDeleteProject: (String) -> Unit,
) {
  var sortMenuExpanded by remember { mutableStateOf(false) }
  var renameTarget by remember { mutableStateOf<ProjectEntity?>(null) }
  var renameDraft by remember { mutableStateOf("") }
  var deleteTarget by remember { mutableStateOf<ProjectEntity?>(null) }

  Box(modifier = Modifier.fillMaxSize().testTag("projects_screen")) {
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column {
            Text("Project Manager", style = MaterialTheme.typography.headlineSmall)
            Text(
              text = "${projects.size} matching workspace(s)",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Box {
            IconButton(
              onClick = { sortMenuExpanded = true },
              modifier = Modifier.testTag("sort_projects_button"),
            ) {
              Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = "Sort projects")
            }
            DropdownMenu(
              expanded = sortMenuExpanded,
              onDismissRequest = { sortMenuExpanded = false },
            ) {
              ProjectSortOrder.entries.forEach { order ->
                DropdownMenuItem(
                  text = {
                    Text(
                      if (order == sortOrder) "• ${order.label}" else order.label,
                      color =
                        if (order == sortOrder) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                    )
                  },
                  onClick = {
                    onSortChange(order)
                    sortMenuExpanded = false
                  },
                )
              }
            }
          }
        }
      }

      item {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = onSearchChange,
          placeholder = { Text("Search by name, language, or format") },
          leadingIcon = {
            Icon(Icons.Default.Search, contentDescription = stringResource(R.string.cd_search))
          },
          trailingIcon = {
            if (searchQuery.isNotEmpty()) {
              IconButton(onClick = { onSearchChange("") }) {
                Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.cd_clear))
              }
            }
          },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("project_search_input"),
        )
      }

      item {
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          ProjectFilter.entries.forEach { f ->
            FilterChip(
              selected = filter == f,
              onClick = { onFilterChange(f) },
              label = { Text(f.label) },
              modifier = Modifier.testTag("filter_chip_${f.name.lowercase()}"),
            )
          }
        }
      }

      if (projects.isEmpty()) {
        item {
          EmptyWorkspacePrompt(
            icon = Icons.Default.FolderZip,
            title = "No Matching Projects",
            subtitle = "Import an APK, archive, folder, or source file using the + button.",
          )
        }
      } else {
        items(projects, key = { it.id }) { proj ->
          var menuOpen by remember { mutableStateOf(false) }
          val isActive = proj.id == activeProjectId
          val formatName =
            runCatching { ProjectFormat.valueOf(proj.originalFormat).displayName }
              .getOrDefault(proj.originalFormat)

          EditorialCard(
            containerColor =
              if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
              else MaterialTheme.colorScheme.surface,
            modifier =
              Modifier.clickable { onSelectProject(proj.id) }
                .testTag("project_card_${proj.id}"),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.Top,
              horizontalArrangement = Arrangement.SpaceBetween,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = proj.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                  )
                  if (proj.isArchived) {
                    StatusPill("ARCHIVED", BadgeTone.NEUTRAL)
                  }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                  text = "$formatName • ${proj.buildSystem}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }

              Box {
                IconButton(
                  onClick = { menuOpen = true },
                  modifier = Modifier.testTag("project_menu_${proj.id}"),
                ) {
                  Icon(
                    Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.cd_more_options),
                  )
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                  DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    onClick = {
                      menuOpen = false
                      renameTarget = proj
                      renameDraft = proj.name
                    },
                  )
                  DropdownMenuItem(
                    text = { Text("Duplicate") },
                    leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                    onClick = {
                      menuOpen = false
                      onDuplicateProject(proj.id)
                    },
                  )
                  DropdownMenuItem(
                    text = { Text(if (proj.isArchived) "Unarchive" else "Archive") },
                    leadingIcon = {
                      Icon(
                        if (proj.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                        contentDescription = null,
                      )
                    },
                    onClick = {
                      menuOpen = false
                      onArchiveProject(proj.id, !proj.isArchived)
                    },
                  )
                  DropdownMenuItem(
                    text = { Text("Export ZIP") },
                    leadingIcon = { Icon(Icons.Default.FolderZip, contentDescription = null) },
                    onClick = {
                      menuOpen = false
                      onExportProject(proj.id)
                    },
                  )
                  DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                      Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                      )
                    },
                    onClick = {
                      menuOpen = false
                      deleteTarget = proj
                    },
                  )
                }
              }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              StatusPill(
                text = proj.status,
                tone =
                  when (proj.status) {
                    "TRANSFORMED" -> BadgeTone.SUCCESS
                    "PARTIAL" -> BadgeTone.WARNING
                    else -> BadgeTone.INFO
                  },
              )
              StatusPill(text = "Complexity: ${proj.estimatedComplexity}", tone = BadgeTone.NEUTRAL)
              Spacer(modifier = Modifier.weight(1f))
              Text(
                text = "${proj.fileCount} files • ${formatByteSize(proj.totalBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }

    FloatingActionButton(
      onClick = onImportClick,
      containerColor = MaterialTheme.colorScheme.primary,
      contentColor = MaterialTheme.colorScheme.onPrimary,
      modifier =
        Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("fab_import_project"),
    ) {
      Icon(Icons.Default.Add, contentDescription = "Import project")
    }
  }

  renameTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { renameTarget = null },
      title = { Text("Rename Project") },
      text = {
        OutlinedTextField(
          value = renameDraft,
          onValueChange = { renameDraft = it },
          label = { Text("Project Name") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("rename_project_input"),
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onRenameProject(target.id, renameDraft)
            renameTarget = null
          }
        ) {
          Text("Save")
        }
      },
      dismissButton = {
        TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
      },
    )
  }

  deleteTarget?.let { target ->
    AlertDialog(
      onDismissRequest = { deleteTarget = null },
      title = { Text("Delete Project?") },
      text = {
        Text(
          "This permanently deletes \"${target.name}\", its isolated copy, generated Rust files, and build history."
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onDeleteProject(target.id)
            deleteTarget = null
          }
        ) {
          Text("Delete")
        }
      },
      dismissButton = {
        TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
      },
    )
  }
}
