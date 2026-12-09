import io.github.keiyoushi.gradle.api.ContentWarning

plugins {
    alias(kei.plugins.extension)
}

yuzono {
    name = "ChengguoDJ"
    versionCode = 2
    contentWarning = ContentWarning.NSFW
    libVersion = "16"

    source {
        name = "橙果短剧"
        lang = "zh"
        baseUrl = "https://chengguodj.com"
    }
}
