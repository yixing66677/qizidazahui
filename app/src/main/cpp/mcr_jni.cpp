#include <jni.h>
#include <android/log.h>
#include <stdint.h>
#include <string.h>

#include "fan_calculator.h"

using namespace mahjong;

static inline tile_t idx_to_tile(jint idx) {
    if (idx < 0 || idx >= 34) return 0;
    if (idx < 9) return make_tile(TILE_SUIT_CHARACTERS, (rank_t)(idx + 1));
    if (idx < 18) return make_tile(TILE_SUIT_BAMBOO, (rank_t)(idx - 9 + 1));
    if (idx < 27) return make_tile(TILE_SUIT_DOTS, (rank_t)(idx - 18 + 1));
    return make_tile(TILE_SUIT_HONORS, (rank_t)(idx - 27 + 1));
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_example_xiangqi_games_popular_McrFanNative_calc(
        JNIEnv *env, jclass, jintArray packsArr, jintArray handArr,
        jint winTileIdx, jint winFlags, jint seatWind, jint prevalentWind) {
    jint out[FAN_TABLE_SIZE + 1];
    memset(out, 0, sizeof(out));

    jsize plen = packsArr ? env->GetArrayLength(packsArr) : 0;
    jsize hlen = handArr ? env->GetArrayLength(handArr) : 0;
    if (plen % 3 != 0 || plen / 3 > 5 || hlen > 13) {
        out[0] = -100;
        jintArray ret = env->NewIntArray(FAN_TABLE_SIZE + 1);
        env->SetIntArrayRegion(ret, 0, FAN_TABLE_SIZE + 1, out);
        return ret;
    }

    jint *packs = nullptr;
    jint *hand = nullptr;
    if (plen > 0) packs = env->GetIntArrayElements(packsArr, nullptr);
    if (hlen > 0) hand = env->GetIntArrayElements(handArr, nullptr);

    calculate_param_t param = {};
    int packCount = plen / 3;
    param.hand_tiles.pack_count = packCount;
    bool valid = true;
    for (int i = 0; i < packCount; i++) {
        int type = packs[i * 3];
        int tileIdx = packs[i * 3 + 1];
        int offer = packs[i * 3 + 2];
        int packCode = PACK_TYPE_NONE;
        if (type == 0) packCode = PACK_TYPE_CHOW;
        else if (type == 1) packCode = PACK_TYPE_PUNG;
        else if (type == 2) packCode = PACK_TYPE_KONG;
        if (packCode == PACK_TYPE_NONE || offer < 0 || offer > 3) {
            out[0] = -101;
            valid = false;
            break;
        }
        param.hand_tiles.fixed_packs[i] = make_pack((uint8_t)offer, (uint8_t)packCode, idx_to_tile(tileIdx));
    }
    if (valid) {
        param.hand_tiles.tile_count = hlen;
        for (int i = 0; i < hlen; i++) {
            param.hand_tiles.standing_tiles[i] = idx_to_tile(hand[i]);
        }
        param.win_tile = idx_to_tile(winTileIdx);
        param.flower_count = 0;
        param.win_flag = (win_flag_t)(winFlags & 0xFF);
        param.seat_wind = (wind_t)(seatWind & 3);
        param.prevalent_wind = (wind_t)(prevalentWind & 3);

        fan_table_t table = {};
        int re = calculate_fan(&param, &table);
        out[0] = re;
        if (re > 0) {
            for (int i = 0; i < FAN_TABLE_SIZE; i++) out[i + 1] = table[i];
        }
    }

    if (packs) env->ReleaseIntArrayElements(packsArr, packs, JNI_ABORT);
    if (hand) env->ReleaseIntArrayElements(handArr, hand, JNI_ABORT);
    jintArray ret = env->NewIntArray(FAN_TABLE_SIZE + 1);
    env->SetIntArrayRegion(ret, 0, FAN_TABLE_SIZE + 1, out);
    return ret;
}