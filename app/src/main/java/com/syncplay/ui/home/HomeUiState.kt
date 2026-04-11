package com.syncplay.ui.home

data class HomeUiState(
    val isLoading: Boolean = false,
    val isDatabaseConnected: Boolean = true,
    val errorMessage: String? = null
)
