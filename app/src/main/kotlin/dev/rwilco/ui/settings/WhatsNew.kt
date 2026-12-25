package dev.rwilco.ui.settings

import androidx.annotation.ArrayRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import dev.rwilco.BuildConfig
import dev.rwilco.R
import dev.rwilco.ui.theme.Tokens

/**
 * One release worth announcing: its code, its name, and its bullets (a string-array resource).
 *
 * [summarises] marks an entry that speaks for everything it carried — a promotion of the alpha
 * channel to beta. Beta moves in jumps of twenty or thirty releases and will keep doing so, and
 * the entries it jumps over were written for the channel that tests the app, one per build and
 * technical by design. Handing all of them to somebody who just wanted their reminders is not a
 * change log, it is a wall. So a summarising entry ends the list: see [entriesFor].
 */
data class Release(
    val versionCode: Int,
    val name: String,
    @ArrayRes val bulletsRes: Int,
    val summarises: Boolean = false,
)

/**
 * Newest first. Empty until there is a release worth a word; the sheet then never appears.
 *
 * **The head of this list is the build.** It stopped at 0.20.0 once and nobody noticed for
 * forty-five releases, because a sheet with nothing to say says nothing; `WhatsNewTest` now
 * refuses a build whose code is not the first entry here, so a release cannot be cut without
 * its line. The thirty versions that went unannounced are one entry, keyed to the build that
 * brought the notes back, so a phone that last saw 0.20.0 is told once what happened since.
 */
val RELEASES: List<Release> = listOf(
    Release(versionCode = 295, name = "0.231.0", bulletsRes = R.array.whats_new_0_231_0),
    Release(versionCode = 294, name = "0.230.0", bulletsRes = R.array.whats_new_0_230_0),
    Release(versionCode = 293, name = "0.229.0", bulletsRes = R.array.whats_new_0_229_0),
    Release(versionCode = 292, name = "0.228.0", bulletsRes = R.array.whats_new_0_228_0),
    Release(versionCode = 291, name = "0.227.0", bulletsRes = R.array.whats_new_0_227_0),
    Release(versionCode = 290, name = "0.226.0", bulletsRes = R.array.whats_new_0_226_0),
    Release(versionCode = 289, name = "0.225.0", bulletsRes = R.array.whats_new_0_225_0),
    Release(versionCode = 288, name = "0.224.0", bulletsRes = R.array.whats_new_0_224_0),
    Release(versionCode = 287, name = "0.223.0", bulletsRes = R.array.whats_new_0_223_0),
    Release(versionCode = 286, name = "0.222.0", bulletsRes = R.array.whats_new_0_222_0),
    Release(versionCode = 285, name = "0.221.0", bulletsRes = R.array.whats_new_0_221_0),
    Release(versionCode = 284, name = "0.220.0", bulletsRes = R.array.whats_new_0_220_0),
    Release(versionCode = 283, name = "0.219.0", bulletsRes = R.array.whats_new_0_219_0),
    Release(versionCode = 282, name = "0.218.0", bulletsRes = R.array.whats_new_0_218_0),
    Release(versionCode = 281, name = "0.217.0", bulletsRes = R.array.whats_new_0_217_0),
    Release(versionCode = 280, name = "0.216.0", bulletsRes = R.array.whats_new_0_216_0),
    Release(versionCode = 279, name = "0.215.0", bulletsRes = R.array.whats_new_0_215_0),
    Release(versionCode = 278, name = "0.214.0", bulletsRes = R.array.whats_new_0_214_0),
    Release(versionCode = 277, name = "0.213.0", bulletsRes = R.array.whats_new_0_213_0),
    Release(versionCode = 276, name = "0.212.0", bulletsRes = R.array.whats_new_0_212_0),
    Release(versionCode = 275, name = "0.211.0", bulletsRes = R.array.whats_new_0_211_0),
    Release(versionCode = 274, name = "0.210.0", bulletsRes = R.array.whats_new_0_210_0),
    Release(versionCode = 273, name = "0.209.0", bulletsRes = R.array.whats_new_0_209_0),
    Release(versionCode = 272, name = "0.208.0", bulletsRes = R.array.whats_new_0_208_0),
    Release(versionCode = 271, name = "0.207.0", bulletsRes = R.array.whats_new_0_207_0, summarises = true),
    Release(versionCode = 270, name = "0.206.0", bulletsRes = R.array.whats_new_0_206_0),
    Release(versionCode = 269, name = "0.205.0", bulletsRes = R.array.whats_new_0_205_0),
    Release(versionCode = 268, name = "0.204.0", bulletsRes = R.array.whats_new_0_204_0),
    Release(versionCode = 267, name = "0.203.0", bulletsRes = R.array.whats_new_0_203_0),
    Release(versionCode = 266, name = "0.202.0", bulletsRes = R.array.whats_new_0_202_0),
    Release(versionCode = 265, name = "0.200.0", bulletsRes = R.array.whats_new_0_200_0),
    Release(versionCode = 264, name = "0.199.2", bulletsRes = R.array.whats_new_0_199_2),
    Release(versionCode = 263, name = "0.199.1", bulletsRes = R.array.whats_new_0_199_1),
    Release(versionCode = 262, name = "0.199.0", bulletsRes = R.array.whats_new_0_199_0),
    Release(versionCode = 261, name = "0.198.0", bulletsRes = R.array.whats_new_0_198_0),
    Release(versionCode = 260, name = "0.197.0", bulletsRes = R.array.whats_new_0_197_0),
    Release(versionCode = 259, name = "0.196.0", bulletsRes = R.array.whats_new_0_196_0),
    Release(versionCode = 258, name = "0.195.0", bulletsRes = R.array.whats_new_0_195_0),
    Release(versionCode = 257, name = "0.194.0", bulletsRes = R.array.whats_new_0_194_0),
    Release(versionCode = 256, name = "0.193.0", bulletsRes = R.array.whats_new_0_193_0),
    Release(versionCode = 255, name = "0.192.1", bulletsRes = R.array.whats_new_0_192_1),
    Release(versionCode = 254, name = "0.192.0", bulletsRes = R.array.whats_new_0_192_0),
    Release(versionCode = 253, name = "0.191.0", bulletsRes = R.array.whats_new_0_191_0),
    Release(versionCode = 252, name = "0.190.1", bulletsRes = R.array.whats_new_0_190_1),
    Release(versionCode = 251, name = "0.190.0", bulletsRes = R.array.whats_new_0_190_0),
    Release(versionCode = 250, name = "0.189.0", bulletsRes = R.array.whats_new_0_189_0),
    Release(versionCode = 249, name = "0.188.0", bulletsRes = R.array.whats_new_0_188_0),
    Release(versionCode = 248, name = "0.187.1", bulletsRes = R.array.whats_new_0_187_1),
    Release(versionCode = 247, name = "0.187.0", bulletsRes = R.array.whats_new_0_187_0),
    Release(versionCode = 246, name = "0.186.0", bulletsRes = R.array.whats_new_0_186_0),
    Release(versionCode = 245, name = "0.185.0", bulletsRes = R.array.whats_new_0_185_0),
    Release(versionCode = 244, name = "0.184.1", bulletsRes = R.array.whats_new_0_184_1),
    Release(versionCode = 243, name = "0.184.0", bulletsRes = R.array.whats_new_0_184_0),
    Release(versionCode = 242, name = "0.183.1", bulletsRes = R.array.whats_new_0_183_1),
    Release(versionCode = 241, name = "0.183.0", bulletsRes = R.array.whats_new_0_183_0),
    Release(versionCode = 240, name = "0.182.0", bulletsRes = R.array.whats_new_0_182_0),
    Release(versionCode = 239, name = "0.181.0", bulletsRes = R.array.whats_new_0_181_0),
    Release(versionCode = 238, name = "0.180.0", bulletsRes = R.array.whats_new_0_180_0),
    Release(versionCode = 237, name = "0.179.0", bulletsRes = R.array.whats_new_0_179_0),
    Release(versionCode = 236, name = "0.178.1", bulletsRes = R.array.whats_new_0_178_1),
    Release(versionCode = 235, name = "0.178.0", bulletsRes = R.array.whats_new_0_178_0),
    Release(versionCode = 234, name = "0.177.0", bulletsRes = R.array.whats_new_0_177_0),
    Release(versionCode = 233, name = "0.176.0", bulletsRes = R.array.whats_new_0_176_0),
    Release(versionCode = 232, name = "0.175.0", bulletsRes = R.array.whats_new_0_175_0),
    Release(versionCode = 231, name = "0.174.0", bulletsRes = R.array.whats_new_0_174_0),
    Release(versionCode = 230, name = "0.173.0", bulletsRes = R.array.whats_new_0_173_0),
    Release(versionCode = 229, name = "0.172.0", bulletsRes = R.array.whats_new_0_172_0),
    Release(versionCode = 228, name = "0.171.0", bulletsRes = R.array.whats_new_0_171_0),
    Release(versionCode = 227, name = "0.170.0", bulletsRes = R.array.whats_new_0_170_0),
    Release(versionCode = 226, name = "0.169.0", bulletsRes = R.array.whats_new_0_169_0),
    Release(versionCode = 225, name = "0.168.0", bulletsRes = R.array.whats_new_0_168_0),
    Release(versionCode = 224, name = "0.167.0", bulletsRes = R.array.whats_new_0_167_0),
    Release(versionCode = 223, name = "0.166.0", bulletsRes = R.array.whats_new_0_166_0),
    Release(versionCode = 222, name = "0.165.0", bulletsRes = R.array.whats_new_0_165_0),
    Release(versionCode = 221, name = "0.164.0", bulletsRes = R.array.whats_new_0_164_0),
    Release(versionCode = 220, name = "0.163.0", bulletsRes = R.array.whats_new_0_163_0),
    Release(versionCode = 219, name = "0.162.0", bulletsRes = R.array.whats_new_0_162_0),
    Release(versionCode = 218, name = "0.161.0", bulletsRes = R.array.whats_new_0_161_0),
    Release(versionCode = 217, name = "0.160.0", bulletsRes = R.array.whats_new_0_160_0),
    Release(versionCode = 216, name = "0.159.0", bulletsRes = R.array.whats_new_0_159_0),
    Release(versionCode = 215, name = "0.158.0", bulletsRes = R.array.whats_new_0_158_0),
    Release(versionCode = 214, name = "0.157.0", bulletsRes = R.array.whats_new_0_157_0),
    Release(versionCode = 213, name = "0.156.0", bulletsRes = R.array.whats_new_0_156_0),
    Release(versionCode = 212, name = "0.155.0", bulletsRes = R.array.whats_new_0_155_0),
    Release(versionCode = 211, name = "0.154.0", bulletsRes = R.array.whats_new_0_154_0),
    Release(versionCode = 210, name = "0.153.0", bulletsRes = R.array.whats_new_0_153_0),
    Release(versionCode = 209, name = "0.152.0", bulletsRes = R.array.whats_new_0_152_0),
    Release(versionCode = 208, name = "0.151.0", bulletsRes = R.array.whats_new_0_151_0),
    Release(versionCode = 207, name = "0.150.0", bulletsRes = R.array.whats_new_0_150_0),
    Release(versionCode = 206, name = "0.149.0", bulletsRes = R.array.whats_new_0_149_0),
    Release(versionCode = 205, name = "0.148.0", bulletsRes = R.array.whats_new_0_148_0),
    Release(versionCode = 204, name = "0.147.0", bulletsRes = R.array.whats_new_0_147_0),
    Release(versionCode = 203, name = "0.146.0", bulletsRes = R.array.whats_new_0_146_0),
    Release(versionCode = 202, name = "0.145.0", bulletsRes = R.array.whats_new_0_145_0),
    Release(versionCode = 201, name = "0.144.0", bulletsRes = R.array.whats_new_0_144_0),
    Release(versionCode = 200, name = "0.143.0", bulletsRes = R.array.whats_new_0_143_0),
    Release(versionCode = 199, name = "0.142.0", bulletsRes = R.array.whats_new_0_142_0),
    Release(versionCode = 198, name = "0.141.0", bulletsRes = R.array.whats_new_0_141_0),
    Release(versionCode = 197, name = "0.140.0", bulletsRes = R.array.whats_new_0_140_0),
    Release(versionCode = 196, name = "0.139.0", bulletsRes = R.array.whats_new_0_139_0),
    Release(versionCode = 195, name = "0.138.0", bulletsRes = R.array.whats_new_0_138_0),
    Release(versionCode = 194, name = "0.137.0", bulletsRes = R.array.whats_new_0_137_0),
    Release(versionCode = 193, name = "0.136.0", bulletsRes = R.array.whats_new_0_136_0),
    Release(versionCode = 192, name = "0.135.0", bulletsRes = R.array.whats_new_0_135_0),
    Release(versionCode = 191, name = "0.134.0", bulletsRes = R.array.whats_new_0_134_0),
    Release(versionCode = 190, name = "0.133.0", bulletsRes = R.array.whats_new_0_133_0),
    Release(versionCode = 189, name = "0.132.0", bulletsRes = R.array.whats_new_0_132_0),
    Release(versionCode = 188, name = "0.131.0", bulletsRes = R.array.whats_new_0_131_0),
    Release(versionCode = 187, name = "0.130.0", bulletsRes = R.array.whats_new_0_130_0),
    Release(versionCode = 186, name = "0.129.0", bulletsRes = R.array.whats_new_0_129_0),
    Release(versionCode = 185, name = "0.128.0", bulletsRes = R.array.whats_new_0_128_0),
    Release(versionCode = 184, name = "0.127.0", bulletsRes = R.array.whats_new_0_127_0, summarises = true),
    Release(versionCode = 183, name = "0.126.0", bulletsRes = R.array.whats_new_0_126_0),
    Release(versionCode = 182, name = "0.125.0", bulletsRes = R.array.whats_new_0_125_0),
    Release(versionCode = 181, name = "0.124.0", bulletsRes = R.array.whats_new_0_124_0),
    Release(versionCode = 180, name = "0.123.0", bulletsRes = R.array.whats_new_0_123_0),
    Release(versionCode = 179, name = "0.122.0", bulletsRes = R.array.whats_new_0_122_0),
    Release(versionCode = 178, name = "0.121.0", bulletsRes = R.array.whats_new_0_121_0),
    Release(versionCode = 177, name = "0.120.0", bulletsRes = R.array.whats_new_0_120_0),
    Release(versionCode = 176, name = "0.119.0", bulletsRes = R.array.whats_new_0_119_0),
    Release(versionCode = 175, name = "0.118.0", bulletsRes = R.array.whats_new_0_118_0),
    Release(versionCode = 174, name = "0.117.0", bulletsRes = R.array.whats_new_0_117_0),
    Release(versionCode = 173, name = "0.116.0", bulletsRes = R.array.whats_new_0_116_0),
    Release(versionCode = 172, name = "0.115.0", bulletsRes = R.array.whats_new_0_115_0, summarises = true),
    Release(versionCode = 171, name = "0.114.0", bulletsRes = R.array.whats_new_0_114_0),
    Release(versionCode = 170, name = "0.113.0", bulletsRes = R.array.whats_new_0_113_0),
    Release(versionCode = 169, name = "0.112.0", bulletsRes = R.array.whats_new_0_112_0),
    Release(versionCode = 168, name = "0.111.0", bulletsRes = R.array.whats_new_0_111_0),
    Release(versionCode = 167, name = "0.110.0", bulletsRes = R.array.whats_new_0_110_0),
    Release(versionCode = 166, name = "0.109.0", bulletsRes = R.array.whats_new_0_109_0),
    Release(versionCode = 165, name = "0.108.0", bulletsRes = R.array.whats_new_0_108_0),
    Release(versionCode = 164, name = "0.107.1", bulletsRes = R.array.whats_new_0_107_1),
    Release(versionCode = 163, name = "0.107.0", bulletsRes = R.array.whats_new_0_107_0),
    Release(versionCode = 162, name = "0.106.0", bulletsRes = R.array.whats_new_0_106_0),
    Release(versionCode = 161, name = "0.105.2", bulletsRes = R.array.whats_new_0_105_2),
    Release(versionCode = 160, name = "0.105.1", bulletsRes = R.array.whats_new_0_105_1),
    Release(versionCode = 159, name = "0.105.0", bulletsRes = R.array.whats_new_0_105_0),
    Release(versionCode = 158, name = "0.104.1", bulletsRes = R.array.whats_new_0_104_1),
    Release(versionCode = 157, name = "0.104.0", bulletsRes = R.array.whats_new_0_104_0),
    Release(versionCode = 156, name = "0.103.0", bulletsRes = R.array.whats_new_0_103_0),
    Release(versionCode = 155, name = "0.102.0", bulletsRes = R.array.whats_new_0_102_0),
    Release(versionCode = 154, name = "0.101.0", bulletsRes = R.array.whats_new_0_101_0),
    Release(versionCode = 153, name = "0.100.0", bulletsRes = R.array.whats_new_0_100_0),
    Release(versionCode = 152, name = "0.99.1", bulletsRes = R.array.whats_new_0_99_1),
    Release(versionCode = 151, name = "0.99.0", bulletsRes = R.array.whats_new_0_99_0),
    Release(versionCode = 150, name = "0.98.0", bulletsRes = R.array.whats_new_0_98_0),
    Release(versionCode = 149, name = "0.97.1", bulletsRes = R.array.whats_new_0_97_1),
    Release(versionCode = 148, name = "0.97.0", bulletsRes = R.array.whats_new_0_97_0),
    Release(versionCode = 147, name = "0.96.0", bulletsRes = R.array.whats_new_0_96_0),
    Release(versionCode = 146, name = "0.95.0", bulletsRes = R.array.whats_new_0_95_0),
    Release(versionCode = 145, name = "0.94.0", bulletsRes = R.array.whats_new_0_94_0),
    Release(versionCode = 144, name = "0.93.0", bulletsRes = R.array.whats_new_0_93_0),
    Release(versionCode = 143, name = "0.92.0", bulletsRes = R.array.whats_new_0_92_0),
    Release(versionCode = 142, name = "0.91.0", bulletsRes = R.array.whats_new_0_91_0),
    Release(versionCode = 141, name = "0.90.0", bulletsRes = R.array.whats_new_0_90_0),
    Release(versionCode = 140, name = "0.89.0", bulletsRes = R.array.whats_new_0_89_0),
    Release(versionCode = 139, name = "0.88.0", bulletsRes = R.array.whats_new_0_88_0),
    Release(versionCode = 138, name = "0.87.0", bulletsRes = R.array.whats_new_0_87_0),
    Release(versionCode = 137, name = "0.86.0", bulletsRes = R.array.whats_new_0_86_0),
    Release(versionCode = 136, name = "0.85.0", bulletsRes = R.array.whats_new_0_85_0),
    Release(versionCode = 135, name = "0.84.0", bulletsRes = R.array.whats_new_0_84_0),
    Release(versionCode = 134, name = "0.83.0", bulletsRes = R.array.whats_new_0_83_0),
    Release(versionCode = 133, name = "0.82.0", bulletsRes = R.array.whats_new_0_82_0),
    Release(versionCode = 132, name = "0.81.0", bulletsRes = R.array.whats_new_0_81_0),
    Release(versionCode = 131, name = "0.80.0", bulletsRes = R.array.whats_new_0_80_0),
    Release(versionCode = 130, name = "0.79.0", bulletsRes = R.array.whats_new_0_79_0),
    Release(versionCode = 129, name = "0.78.0", bulletsRes = R.array.whats_new_0_78_0),
    Release(versionCode = 128, name = "0.77.0", bulletsRes = R.array.whats_new_0_77_0),
    Release(versionCode = 127, name = "0.76.0", bulletsRes = R.array.whats_new_0_76_0),
    Release(versionCode = 126, name = "0.75.0", bulletsRes = R.array.whats_new_0_75_0),
    Release(versionCode = 125, name = "0.74.0", bulletsRes = R.array.whats_new_0_74_0),
    Release(versionCode = 124, name = "0.73.0", bulletsRes = R.array.whats_new_0_73_0),
    Release(versionCode = 123, name = "0.72.0", bulletsRes = R.array.whats_new_0_72_0),
    Release(versionCode = 122, name = "0.71.0", bulletsRes = R.array.whats_new_0_71_0),
    Release(versionCode = 121, name = "0.70.0", bulletsRes = R.array.whats_new_0_70_0),
    Release(versionCode = 120, name = "0.69.0", bulletsRes = R.array.whats_new_0_69_0),
    Release(versionCode = 119, name = "0.68.0", bulletsRes = R.array.whats_new_0_68_0),
    Release(versionCode = 118, name = "0.67.0", bulletsRes = R.array.whats_new_0_67_0),
    Release(versionCode = 117, name = "0.66.2", bulletsRes = R.array.whats_new_0_66_2),
    Release(versionCode = 116, name = "0.66.1", bulletsRes = R.array.whats_new_0_66_1),
    Release(versionCode = 115, name = "0.66.0", bulletsRes = R.array.whats_new_0_66_0),
    Release(versionCode = 114, name = "0.65.3", bulletsRes = R.array.whats_new_0_65_3),
    Release(versionCode = 113, name = "0.65.2", bulletsRes = R.array.whats_new_0_65_2),
    Release(versionCode = 112, name = "0.65.1", bulletsRes = R.array.whats_new_0_65_1),
    Release(versionCode = 111, name = "0.65.0", bulletsRes = R.array.whats_new_0_65_0),
    Release(versionCode = 110, name = "0.64.0", bulletsRes = R.array.whats_new_0_64_0),
    Release(versionCode = 109, name = "0.63.0", bulletsRes = R.array.whats_new_0_63_0),
    Release(versionCode = 108, name = "0.62.0", bulletsRes = R.array.whats_new_0_62_0),
    Release(versionCode = 107, name = "0.61.1", bulletsRes = R.array.whats_new_0_61_1),
    Release(versionCode = 106, name = "0.61.0", bulletsRes = R.array.whats_new_0_61_0),
    Release(versionCode = 105, name = "0.60.0", bulletsRes = R.array.whats_new_0_60_0),
    Release(versionCode = 104, name = "0.59.0", bulletsRes = R.array.whats_new_0_59_0),
    Release(versionCode = 103, name = "0.58.0", bulletsRes = R.array.whats_new_0_58_0),
    Release(versionCode = 102, name = "0.57.0", bulletsRes = R.array.whats_new_0_57_0),
    Release(versionCode = 101, name = "0.56.0", bulletsRes = R.array.whats_new_0_56_0),
    Release(versionCode = 100, name = "0.55.0", bulletsRes = R.array.whats_new_0_55_0),
    Release(versionCode = 99, name = "0.54.0", bulletsRes = R.array.whats_new_0_54_0),
    Release(versionCode = 98, name = "0.53.0", bulletsRes = R.array.whats_new_0_53_0),
    Release(versionCode = 97, name = "0.52.0", bulletsRes = R.array.whats_new_0_52_0),
    Release(versionCode = 96, name = "0.51.0", bulletsRes = R.array.whats_new_0_51_0),
    Release(versionCode = 95, name = "0.21 – 0.50", bulletsRes = R.array.whats_new_0_21_to_0_50),
    Release(versionCode = 50, name = "0.20.0", bulletsRes = R.array.whats_new_0_20_0),
    Release(versionCode = 49, name = "0.19.3", bulletsRes = R.array.whats_new_0_19_3),
    Release(versionCode = 48, name = "0.19.2", bulletsRes = R.array.whats_new_0_19_2),
    Release(versionCode = 47, name = "0.19.1", bulletsRes = R.array.whats_new_0_19_1),
    Release(versionCode = 46, name = "0.19.0", bulletsRes = R.array.whats_new_0_19_0),
    Release(versionCode = 45, name = "0.18.2", bulletsRes = R.array.whats_new_0_18_2),
    Release(versionCode = 44, name = "0.18.1", bulletsRes = R.array.whats_new_0_18_1),
    Release(versionCode = 43, name = "0.18.0", bulletsRes = R.array.whats_new_0_18_0),
    Release(versionCode = 42, name = "0.17.1", bulletsRes = R.array.whats_new_0_17_1),
    Release(versionCode = 41, name = "0.17.0", bulletsRes = R.array.whats_new_0_17_0),
    Release(versionCode = 40, name = "0.16.0", bulletsRes = R.array.whats_new_0_16_0),
    Release(versionCode = 39, name = "0.15.2", bulletsRes = R.array.whats_new_0_15_2),
    Release(versionCode = 38, name = "0.15.1", bulletsRes = R.array.whats_new_0_15_1),
    Release(versionCode = 37, name = "0.15.0", bulletsRes = R.array.whats_new_0_15_0),
    Release(versionCode = 36, name = "0.14.0", bulletsRes = R.array.whats_new_0_14_0),
    Release(versionCode = 35, name = "0.13.0", bulletsRes = R.array.whats_new_0_13_0),
    Release(versionCode = 34, name = "0.12.0", bulletsRes = R.array.whats_new_0_12_0),
    Release(versionCode = 33, name = "0.11.4", bulletsRes = R.array.whats_new_0_11_4),
    Release(versionCode = 32, name = "0.11.3", bulletsRes = R.array.whats_new_0_11_3),
    Release(versionCode = 31, name = "0.11.2", bulletsRes = R.array.whats_new_0_11_2),
    Release(versionCode = 30, name = "0.11.1", bulletsRes = R.array.whats_new_0_11_1),
    Release(versionCode = 29, name = "0.11.0", bulletsRes = R.array.whats_new_0_11_0),
    Release(versionCode = 28, name = "0.10.0", bulletsRes = R.array.whats_new_0_10_0),
    Release(versionCode = 27, name = "0.9.0", bulletsRes = R.array.whats_new_0_9_0),
    Release(versionCode = 26, name = "0.8.0", bulletsRes = R.array.whats_new_0_8_0),
    Release(versionCode = 25, name = "0.7.7", bulletsRes = R.array.whats_new_0_7_7),
    Release(versionCode = 24, name = "0.7.6", bulletsRes = R.array.whats_new_0_7_6),
    Release(versionCode = 23, name = "0.7.5", bulletsRes = R.array.whats_new_0_7_5),
    Release(versionCode = 22, name = "0.7.4", bulletsRes = R.array.whats_new_0_7_4),
    Release(versionCode = 21, name = "0.7.3", bulletsRes = R.array.whats_new_0_7_3),
    Release(versionCode = 20, name = "0.7.2", bulletsRes = R.array.whats_new_0_7_2),
    Release(versionCode = 19, name = "0.7.1", bulletsRes = R.array.whats_new_0_7_1),
    Release(versionCode = 18, name = "0.7.0", bulletsRes = R.array.whats_new_0_7_0),
    Release(versionCode = 17, name = "0.6.1", bulletsRes = R.array.whats_new_0_6_1),
    Release(versionCode = 16, name = "0.6.0", bulletsRes = R.array.whats_new_0_6_0),
    Release(versionCode = 15, name = "0.5.2", bulletsRes = R.array.whats_new_0_5_2),
    Release(versionCode = 14, name = "0.5.1", bulletsRes = R.array.whats_new_0_5_1),
    Release(versionCode = 13, name = "0.5.0", bulletsRes = R.array.whats_new_0_5_0),
    Release(versionCode = 12, name = "0.4.3", bulletsRes = R.array.whats_new_0_4_3),
    Release(versionCode = 11, name = "0.4.2", bulletsRes = R.array.whats_new_0_4_2),
    Release(versionCode = 10, name = "0.4.1", bulletsRes = R.array.whats_new_0_4_1),
    Release(versionCode = 9, name = "0.4.0", bulletsRes = R.array.whats_new_0_4_0),
    Release(versionCode = 8, name = "0.3.2", bulletsRes = R.array.whats_new_0_3_2),
    Release(versionCode = 7, name = "0.3.1", bulletsRes = R.array.whats_new_0_3_1),
    Release(versionCode = 6, name = "0.3.0", bulletsRes = R.array.whats_new_0_3_0),
    Release(versionCode = 5, name = "0.2.3", bulletsRes = R.array.whats_new_0_2_3),
    Release(versionCode = 4, name = "0.2.2", bulletsRes = R.array.whats_new_0_2_2),
    Release(versionCode = 2, name = "0.2.0", bulletsRes = R.array.whats_new_0_2_0),
)

/**
 * The releases to show somebody who last saw [lastSeenVersionCode] and now runs
 * [currentVersionCode]. A fresh install (0) is shown nothing: the whole changelog on first
 * launch is noise, and marking it seen is what keeps the next real update announced.
 */
fun entriesFor(lastSeenVersionCode: Int, currentVersionCode: Int, releases: List<Release> = RELEASES): List<Release> {
    if (lastSeenVersionCode <= 0) return emptyList()
    val shown = releases
        .filter { it.versionCode in (lastSeenVersionCode + 1)..currentVersionCode }
        .sortedByDescending { it.versionCode }
    // The newest entry that speaks for what came before it is where the list ends: everything
    // older is what it already said, in the voice of the channel it was said to.
    val summary = shown.indexOfFirst { it.summarises }
    return if (summary < 0) shown else shown.take(summary + 1)
}

/** How many releases Settings offers to look back over. Past five is a history, not a change log. */
const val RECENT_RELEASES = 5

@Composable
fun WhatsNewSheet(lastSeenVersionCode: Int, onSeen: (Int) -> Unit) {
    val current = BuildConfig.VERSION_CODE
    val entries = remember(lastSeenVersionCode) { entriesFor(lastSeenVersionCode, current) }
    if (entries.isEmpty()) {
        // Nothing to say (or a fresh install): record the build so the next one is announced.
        LaunchedEffect(lastSeenVersionCode) { if (lastSeenVersionCode < current) onSeen(current) }
        return
    }
    ReleaseNotesSheet(
        entries = entries,
        title = stringResource(R.string.whats_new_title),
        // Dismissing IS having seen it: there is no other way out, and a sheet that comes back
        // because somebody swiped instead of tapping is a sheet nobody reads the second time.
        onDismiss = { onSeen(current) },
    )
}

/**
 * The release notes, whoever asked for them.
 *
 * Two callers with different bookkeeping and one appearance: the sheet that arrives after an
 * update and marks itself seen, and the one somebody opens from Settings to look back, which
 * marks nothing because looking is not the same as being told.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReleaseNotesSheet(entries: List<Release>, title: String, onDismiss: () -> Unit) {
    val spacing = Tokens.spacing
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(modifier = Modifier.padding(horizontal = spacing.screen)) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(spacing.lg))
            // The button sits OUTSIDE the scrolling part, so a long release can never push the
            // only way out below the fold.
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                for (release in entries) {
                    Text(release.name, style = MaterialTheme.typography.titleMedium)
                    for (bullet in stringArrayResource(release.bulletsRes)) {
                        Text(
                            text = "\u00b7 $bullet",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = spacing.xs),
                        )
                    }
                    Spacer(Modifier.height(spacing.lg))
                }
            }
            Button(
                onClick = onDismiss,
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.onSurface,
                    contentColor = MaterialTheme.colorScheme.surface,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = spacing.md)
                    .heightIn(min = Tokens.sizes.control),
            ) { Text(stringResource(R.string.whats_new_ok), style = MaterialTheme.typography.titleMedium) }
        }
    }
}
