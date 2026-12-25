// SPDX-License-Identifier: GPL-3.0-only
// Torus TV Browser – Copyright (C) 2026 Jonathan Jackson – torusapps.com
// Forks must keep the torusapps.com credit. See NOTICE.
package uk.jj.torustvbrowser

/**
 * The parts below the screens (addresses, downloads, bookmark files, updates) write their messages in English,
 * where the checks read them. They are put into the language being shown only here, as they reach the screen.
 * In English they come out unchanged.
 */
internal object Words {
    fun show(message: String): String = if (Str.english()) message else translated(message) ?: message

    /** For errors that may also carry Android's own English text: null outside English when it isn't one of ours. */
    fun known(message: String): String? = if (Str.english()) message else translated(message)

    private fun translated(message: String): String? {
        exact[message]?.let { return Str.t(it) }
        for ((pattern, id) in patterns) pattern.matchEntire(message)?.let { return Str.f(id, *it.groupValues.drop(1).toTypedArray()) }
        return null
    }

    private val patterns = listOf(
        Regex("A bookmark folder name exceeds (\\d+) characters\\.", RegexOption.DOT_MATCHES_ALL) to R.string.w_a_bookmark_folder_name_exceeds_characters,
        Regex("A bookmark folder path exceeds (\\d+) characters\\.", RegexOption.DOT_MATCHES_ALL) to R.string.w_a_bookmark_folder_path_exceeds_characters,
        Regex("The server did not return a complete file \\(HTTP (\\d+)\\)\\.", RegexOption.DOT_MATCHES_ALL) to R.string.w_the_server_did_not_return_a_complete,
        Regex("The TV couldn't install the update\\. It said: (.*)", RegexOption.DOT_MATCHES_ALL) to R.string.w_the_tv_couldnt_install_the_update_it,
    )

    private val exact = mapOf(
        "Enter a search or web address." to R.string.w_enter_a_search_or_web_address,
        "This address contains unsupported characters or is too long." to R.string.w_this_address_contains_unsupported_characters_o,
        "Enter a valid HTTP or HTTPS address." to R.string.w_enter_a_valid_http_or_https_address,
        "Check the web address, including its host and port." to R.string.w_check_the_web_address_including_its_host,
        "Enter an HTTP or HTTPS address." to R.string.w_enter_an_http_or_https_address,
        "Bookmark files can be up to 16 MB." to R.string.w_bookmark_files_can_be_up_to_16,
        "This export exceeds 16 MB. Remove some large bookmarks and try again." to R.string.w_this_export_exceeds_16_mb_remove_some,
        "File operation cancelled." to R.string.w_file_operation_cancelled,
        "Could not open the selected location." to R.string.w_could_not_open_the_selected_location,
        "Could not open the selected file." to R.string.w_could_not_open_the_selected_file,
        "Import cancelled." to R.string.w_import_cancelled,
        "The file could not be published." to R.string.w_the_file_could_not_be_published,
        "This page crossed a saved-site boundary. Use the address bar to open it directly." to R.string.w_this_page_crossed_a_saved_site_boundary,
        "The site's address could not be found." to R.string.w_the_sites_address_could_not_be_found,
        "The site took too long to respond." to R.string.w_the_site_took_too_long_to_respond,
        "A secure connection could not be established." to R.string.w_a_secure_connection_could_not_be_established,
        "The site could not be reached. Check the connection and try again." to R.string.w_the_site_could_not_be_reached_check,
        "This page could not be loaded." to R.string.w_this_page_could_not_be_loaded,
        "This navigation crosses a remembered site boundary. Open the destination directly." to R.string.w_this_navigation_crosses_a_remembered_site_boun,
        "The Torus page is currently unavailable." to R.string.w_the_torus_page_is_currently_unavailable,
        "The site presented an invalid security certificate." to R.string.w_the_site_presented_an_invalid_security_certifi,
        "Android blocked this page." to R.string.w_android_blocked_this_page,
        "The web renderer closed. Reload to open the page again." to R.string.w_the_web_renderer_closed_reload_to_open,
        "An unsecured redirect was blocked. Enter the HTTP address directly to approve it." to R.string.w_an_unsecured_redirect_was_blocked_enter_the,
        "Couldn't reach torusapps.com. Try again later." to R.string.w_couldnt_reach_torusapps_com_try_again_later,
        "The download stopped. Check the TV's internet and try again." to R.string.w_the_download_stopped_check_the_tvs_internet,
        "The download didn't match the signed list on torusapps.com, so it was thrown away." to R.string.w_the_download_didnt_match_the_signed_list,
        "The download isn't a working app file." to R.string.w_the_download_isnt_a_working_app_file,
        "The download isn't Torus TV Browser." to R.string.w_the_download_isnt_torus_tv_browser,
        "The download isn't newer than this version." to R.string.w_the_download_isnt_newer_than_this_version,
        "The download isn't signed with Torus TV Browser's key, so it was thrown away." to R.string.w_the_download_isnt_signed_with_torus_tv,
        "The signed list names a different key, so nothing was installed." to R.string.w_the_signed_list_names_a_different_key,
        "The saved download changed, so it was thrown away. Try again." to R.string.w_the_saved_download_changed_so_it_was,
        "Android couldn't start the update. Try again." to R.string.w_android_couldnt_start_the_update_try_again,
        "There isn't enough space on the TV. Free some space, then try again." to R.string.w_there_isnt_enough_space_on_the_tv,
        "The TV blocked the update. Check that Torus TV Browser is allowed to install apps." to R.string.w_the_tv_blocked_the_update_check_that,
        "A different copy of Torus TV Browser is on the TV, so it can't be updated in place." to R.string.w_a_different_copy_of_torus_tv_browser,
        "The TV couldn't install the update." to R.string.w_the_tv_couldnt_install_the_update,
        "The selected location could not be opened." to R.string.w_the_selected_location_could_not_be_opened,
        "This download needs a valid web address." to R.string.w_this_download_needs_a_valid_web_address,
        "Download redirected to an unsecured address." to R.string.w_download_redirected_to_an_unsecured_address,
        "Download cancelled." to R.string.w_download_cancelled,
        "The download redirect had no destination." to R.string.w_the_download_redirect_had_no_destination,
        "The download redirect was invalid." to R.string.w_the_download_redirect_was_invalid,
        "The server sent only part of the file. Try downloading it again from the page." to R.string.w_the_server_sent_only_part_of_the,
        "The server returned an unsupported download encoding." to R.string.w_the_server_returned_an_unsupported_download_en,
        "The download ended before the full file arrived." to R.string.w_the_download_ended_before_the_full_file,
        "The site issued too many download redirects." to R.string.w_the_site_issued_too_many_download_redirects,
    )
}
