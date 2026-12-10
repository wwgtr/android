// entiny: used only while the INU_IDENTITY secret is not set yet; delete this file once the secret exists
#pragma once

static const unsigned char inu_key[] = {73,96,57,83,72,227,50,220,26,9,29,38,66,162,47,35,74,130,127,45,205,206,164,43,127,15,143,252,7,240,160,240};
static const unsigned char inu_t0[] = {144,70,201,36,162,64,126,202,95,86,36,46,62,183,59,1,61,4,86,9,247,34,252,47,42,151,90,27,244,12};
static const unsigned char inu_t1[] = {231,136,181,2,24,185,224,31,104,122,117,191,53,250,248,31,114,120,107,68,11,169,19};
static const unsigned char inu_t2[] = {217,36,57,20,153,30,152};
static const unsigned char inu_t3[] = {153,98,225,19,67,237,90};
static const unsigned char inu_t4[] = {16,93,162,238,18,19,198,151,158,238,31,225,207,108,189,252,54,237,230,134,158,139,43,35,50,223,239,123,206,240,180,191,142,38,159,145,172,140,141,134,48,14,60};
static const unsigned char inu_t5[] = {48,78,4,167,5,141,234,129,145,61,134,27,217,250,136,235,24,13,227,20,187,52,32,215,134,51,105,134,238};
static const unsigned char inu_t6[] = {240,105,154,182,71,132,103,134,236,103,86,126,199,72,92,36,225,47,254,166,74};
static const unsigned char inu_t7[] = {189,112,34,90,219,34,65,202,179,255,51,35,52};
#define INU_TEXT_COUNT 8
#define INU_TEXT_TABLE {inu_t0, sizeof(inu_t0)}, {inu_t1, sizeof(inu_t1)}, {inu_t2, sizeof(inu_t2)}, {inu_t3, sizeof(inu_t3)}, {inu_t4, sizeof(inu_t4)}, {inu_t5, sizeof(inu_t5)}, {inu_t6, sizeof(inu_t6)}, {inu_t7, sizeof(inu_t7)}
static const unsigned long long inu_dev_masked = 4962221009944170302ULL;
static const unsigned long long inu_dev_mask = 4962221010877618603ULL;
