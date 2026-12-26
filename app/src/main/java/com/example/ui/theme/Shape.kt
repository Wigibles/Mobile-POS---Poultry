package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

// Material 3 shape scale wired directly into MaterialTheme.shapes so every
// chip, input, card, dialog, and bottom sheet shares consistent radii.
val AlynShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),   // inline pills, micro badges
    small = RoundedCornerShape(12.dp),       // inputs, compact rows, buttons
    medium = RoundedCornerShape(16.dp),      // standard cards, action bars
    large = RoundedCornerShape(20.dp),       // prominent cards, dialogs
    extraLarge = RoundedCornerShape(28.dp)   // hero cards, search bars, sheets
)

// Backwards-compatible aliases inside ui/theme.
val ShapeXS = AlynShapes.extraSmall
val ShapeSM = AlynShapes.small
val ShapeMD = AlynShapes.medium
val ShapeLG = AlynShapes.large
val ShapeXL = AlynShapes.extraLarge
