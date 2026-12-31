/**
 * القيادة — v8.1
 * Main React Native UI
 *
 * v8.1 changes:
 *  - Trajectory lines start at the COIN HIT POINT, not the striker centre
 *  - All lines clipped to board boundary — nothing drawn outside the board
 *  - Trajectory cached: recomputed only when striker actually moves (no per-frame recalc)
 *  - Max 2 wall-bounce segments drawn per shot, each fading out
 *  - Floating button now smoothly snaps to nearest screen edge on release
 *  - Autoplay stability threshold raised: less sensitive to CV jitter → fires more reliably
 *  - Popup fades in/out smoothly
 */

import React, {useState, useEffect, useCallback} from 'react';
import {
  View,
  Text,
  StyleSheet,
  TouchableOpacity,
  Alert,
  Switch,
  ScrollView,
  Platform,
  StatusBar,
  NativeModules,
  Linking,
} from 'react-native';
import Slider from '@react-native-community/slider';

const {OverlayModule} = NativeModules;

type ShotMode = 'ALL' | 'DIRECT' | 'AI' | 'GOLDEN' | 'LUCKY';

const SHOT_MODES: {mode: ShotMode; label: string; desc: string}[] = [
  {mode: 'ALL',    label: 'كل المسارات', desc: 'Show every prediction simultaneously'},
  {mode: 'DIRECT', label: 'مباشر',    desc: 'Striker straight line only'},
  {mode: 'AI',     label: 'تصويب ذكي',    desc: 'Striker + coin chain reactions'},
  {mode: 'GOLDEN', label: 'ذهبي',    desc: 'Up to one cushion bounce'},
  {mode: 'LUCKY',  label: 'حظ',     desc: 'Up to two cushion bounces'},
];

const LINE_LEGEND = [
  {color: '#FFD700', label: '#1 Best (Gold)'},
  {color: '#D4AF37', label: '#2 (Cyan)'},
  {color: '#FF8A00', label: '#3 (Orange)'},
  {color: '#D946EF', label: '#4 (Purple)'},
  {color: '#D4AF37', label: '#5 (Green)'},
];

export default function App() {
  const [hasOverlay, setHasOverlay]           = useState(false);
  const [overlayActive, setOverlayActive]     = useState(false);
  const [autoDetect, setAutoDetect]           = useState(false);
  const [selectedMode, setSelectedMode]       = useState<ShotMode>('ALL');
  const [sensitivity, setSensitivity]         = useState(1.0);
  const [detectThreshold, setDetectThreshold] = useState(36);

  const [autoPlay, setالتسديد التلقائيState]          = useState(false);
  const [autoPlayDelay, setالتسديد التلقائيDelay]     = useState(2.0);
  const [accessibilityReady, setAccessibilityReady] = useState(false);

  useEffect(() => {
    refreshStatus();
    const t = setInterval(refreshStatus, 2000);
    return () => clearInterval(t);
  }, []);

  const refreshStatus = useCallback(async () => {
    try {
      const can = await OverlayModule.canDrawOverlays();
      setHasOverlay(can);
    } catch { setHasOverlay(true); }

    try {
      const active = await OverlayModule.isAutoDetectActive();
      setAutoDetect(active);
    } catch {}

    try {
      const ready = await OverlayModule.isAccessibilityReady();
      setAccessibilityReady(ready);
    } catch { setAccessibilityReady(false); }

    try {
      const ap = await OverlayModule.isالتسديد التلقائيEnabled();
      setالتسديد التلقائيState(ap);
    } catch {}
  }, []);

  const requestOverlay = useCallback(() => {
    try {
      OverlayModule.requestOverlayPermission();
      setTimeout(refreshStatus, 1500);
    } catch {
      Alert.alert('Permission Needed',
        'يرجى منح إذن الظهور فوق التطبيقات من الإعدادات.',
        [{text: 'فتح الإعدادات', onPress: () => Linking.openSettings()}]);
    }
  }, [refreshStatus]);

  const toggleOverlay = useCallback(async () => {
    if (!hasOverlay) { requestOverlay(); return; }
    try {
      if (overlayActive) {
        if (autoPlay) {
          try { await OverlayModule.setالتسديد التلقائي(false); } catch {}
          setالتسديد التلقائيState(false);
        }
        await OverlayModule.stopOverlay();
        setOverlayActive(false);
        setAutoDetect(false);
      } else {
        await OverlayModule.startOverlay();
        setOverlayActive(true);
      }
    } catch (e: any) {
      Alert.alert('خطأ', e.message || 'تعذر تشغيل واجهة التصويب');
    }
  }, [hasOverlay, overlayActive, autoPlay, requestOverlay]);

  const toggleAutoDetect = useCallback(async () => {
    if (!overlayActive) {
      Alert.alert('شغّل واجهة التصويب أولاً',
        'Turn on the واجهة التصويب before enabling auto-detect.');
      return;
    }
    try {
      if (autoDetect) {
        await OverlayModule.stopScreenCapture();
        setAutoDetect(false);
      } else {
        await OverlayModule.requestScreenCapture();
        setTimeout(refreshStatus, 2500);
      }
    } catch (e: any) {
      Alert.alert('خطأ', e.message || 'تعذر تشغيل تسجيل الشاشة');
    }
  }, [overlayActive, autoDetect, refreshStatus]);

  const toggleالتسديد التلقائي = useCallback(async () => {
    if (!overlayActive || !autoDetect) {
      Alert.alert('متطلبات غير مكتملة',
        'Start the Overlay and enable Auto-Detect first, then turn on التسديد التلقائي.');
      return;
    }
    if (!accessibilityReady && !autoPlay) {
      Alert.alert(
        'إذن إمكانية الوصول مطلوب',
        'Enable "القيادة" in Android Accessibility Settings so the app can ' +
        'swipe the striker automatically.',
        [
          {text: 'فتح إمكانية الوصول', onPress: () => OverlayModule.requestAccessibilityPermission()},
          {text: 'إلغاء', style: 'cancel'},
        ]);
      return;
    }
    try {
      const next = !autoPlay;
      await OverlayModule.setالتسديد التلقائي(next);
      setالتسديد التلقائيState(next);
      if (next) {
        Alert.alert(
          'التسديد التلقائي Enabled',
          'انتقل إلى لعبة الكيرم. سيحاول التطبيق التسديد عند اكتشاف لوحة ثابتة، ولن يطلق أثناء وجودك في هذه الشاشة.',
          [{text: 'حسناً'}]);
      }
    } catch (e: any) {
      if (e.code === 'ERR_NO_ACCESSIBILITY') {
        Alert.alert('Accessibility غير جاهز',
          'فعّل خدمة القيادة من إعدادات إمكانية الوصول أولاً.',
          [{text: 'فتح الإعدادات', onPress: () => OverlayModule.requestAccessibilityPermission()}]);
      } else {
        Alert.alert('خطأ', e.message || 'تعذر تشغيل التسديد التلقائي');
      }
    }
  }, [overlayActive, autoDetect, accessibilityReady, autoPlay]);

  const shootNow = useCallback(async () => {
    if (!overlayActive || !autoDetect) {
      Alert.alert('غير جاهز', 'يجب تشغيل واجهة التصويب وكشف القطع أولاً.');
      return;
    }
    if (!accessibilityReady) {
      Alert.alert('Accessibility غير جاهز',
        'فعّل خدمة القيادة من إعدادات إمكانية الوصول أولاً.',
        [{text: 'فتح الإعدادات', onPress: () => OverlayModule.requestAccessibilityPermission()}]);
      return;
    }
    try {
      await OverlayModule.shootNow();
    } catch (e: any) {
      Alert.alert('فشل التسديد', e.message || 'تأكد أنك داخل لعبة الكيرم وأن اللوحة ثابتة');
    }
  }, [overlayActive, autoDetect, accessibilityReady]);

  const handleModeSelect = useCallback((mode: ShotMode) => {
    setSelectedMode(mode);
    try { OverlayModule.setShotMode(mode); } catch {}
  }, []);

  const handleSensitivityChange = useCallback((val: number) => {
    setSensitivity(val);
    try { OverlayModule.setSensitivity(val); } catch {}
  }, []);

  const handleThresholdChange = useCallback((val: number) => {
    setDetectThreshold(val);
    try { OverlayModule.setDetectionThreshold(val); } catch {}
  }, []);

  const handleالتسديد التلقائيDelayChange = useCallback(async (val: number) => {
    setالتسديد التلقائيDelay(val);
    try { await OverlayModule.setالتسديد التلقائيDelay(Math.round(val * 1000)); } catch {}
  }, []);

  return (
    <View style={styles.root}>
      <StatusBar barStyle="light-content" backgroundColor="#050505" />

      <View style={styles.header}>
        <Text style={styles.logo}>القيادة</Text>
        <Text style={styles.subtitle}>مساعد تصويب الكيرم • v8.1</Text>
      </View>

      <ScrollView style={styles.scroll}
        contentContainerStyle={styles.scrollContent}
        showsVerticalScrollIndicator={false}>

        {!hasOverlay && (
          <TouchableOpacity style={styles.permBanner} onPress={requestOverlay}>
            <Text style={styles.permBannerText}>
              اسمح بالظهور فوق التطبيقات لتشغيل واجهة التصويب
            </Text>
            <Text style={styles.permBannerCta}>اضغط لمنح الإذن ←</Text>
          </TouchableOpacity>
        )}

        {/* Overlay + Auto-Detect */}
        <View style={styles.card}>
          <View style={styles.row}>
            <View style={{flex: 1, paddingRight: 8}}>
              <Text style={styles.cardTitle}>واجهة التصويب</Text>
              <Text style={styles.cardSub}>
                {overlayActive
                  ? 'يعمل الآن — خطوط التصويب تظهر فوق لعبة الكيرم'
                  : 'شغّل لعرض خطوط التصويب فوق لعبة الكيرم'}
              </Text>
            </View>
            <Switch value={overlayActive} onValueChange={toggleOverlay}
              trackColor={{false: '#333', true: '#FFD700'}}
              thumbColor={overlayActive ? '#FFF' : '#888'} />
          </View>

          <View style={[styles.row, {marginTop: 14}]}>
            <View style={{flex: 1, paddingRight: 8}}>
              <Text style={styles.cardTitle}>كشف القطع تلقائياً</Text>
              <Text style={styles.cardSub}>
                {autoDetect
                  ? 'تتم قراءة الشاشة وكشف القرص والقطع والجيوب تلقائياً'
                  : 'كشف مباشر لمحتويات الشاشة (يتطلب إذن تسجيل الشاشة مرة واحدة)'}
              </Text>
            </View>
            <Switch value={autoDetect} onValueChange={toggleAutoDetect}
              trackColor={{false: '#333', true: '#D4AF37'}}
              thumbColor={autoDetect ? '#FFF' : '#888'} />
          </View>
        </View>

        {/* التسديد التلقائي */}
        <View style={styles.card}>
          <Text style={styles.cardTitle}>التسديد التلقائي</Text>
          <Text style={styles.cardSub}>
            Automatically swipes the striker. Fires ONLY when the carrom board
            is stable — never while you are on this screen.
            Requires Overlay + Auto-Detect + Accessibility.
          </Text>

          {!accessibilityReady && (
            <TouchableOpacity style={styles.permBanner}
              onPress={() => OverlayModule.requestAccessibilityPermission()}>
              <Text style={styles.permBannerText}>
                خدمة القيادة غير مفعّلة في إعدادات إمكانية الوصول
              </Text>
              <Text style={styles.permBannerCta}>اضغط لفتح الإعدادات ←</Text>
            </TouchableOpacity>
          )}

          <View style={[styles.row, {marginTop: 10}]}>
            <View style={{flex: 1, paddingRight: 8}}>
              <Text style={styles.cardTitle}>إطلاق تلقائي</Text>
              <Text style={styles.cardSub}>
                {autoPlay
                  ? 'مفعّل — انتقل إلى لعبة الكيرم للتسديد عند ثبات اللوحة'
                  : 'متوقف — اضغط لتفعيل التسديد التلقائي'}
              </Text>
            </View>
            <Switch value={autoPlay} onValueChange={toggleالتسديد التلقائي}
              trackColor={{false: '#333', true: '#D4AF37'}}
              thumbColor={autoPlay ? '#FFF' : '#888'} />
          </View>

          <View style={[styles.rowSpread, {marginTop: 12}]}>
            <Text style={styles.cardTitle}>الفاصل بين الضربات</Text>
            <Text style={styles.valueLabel}>{autoPlayDelay.toFixed(1)} s</Text>
          </View>
          <Slider style={styles.slider}
            minimumValue={0.5} maximumValue={5.0} step={0.1}
            value={autoPlayDelay} onValueChange={handleالتسديد التلقائيDelayChange}
            minimumTrackTintColor="#D4AF37" maximumTrackTintColor="#333"
            thumbTintColor="#D4AF37" />
          <View style={styles.rowSpread}>
            <Text style={styles.sliderEndLabel}>سريع (0.5 ثانية)</Text>
            <Text style={styles.sliderEndLabel}>بطيء (5 ثوانٍ)</Text>
          </View>

          <TouchableOpacity
            style={[styles.shootNowBtn,
              (!overlayActive || !autoDetect || !accessibilityReady) && styles.btnDisabled]}
            onPress={shootNow}
            disabled={!overlayActive || !autoDetect || !accessibilityReady}>
            <Text style={styles.shootNowText}>▶  نفّذ أفضل ضربة الآن</Text>
          </TouchableOpacity>
        </View>

        {/* خطوط التوقع */}
        <View style={styles.card}>
          <Text style={styles.cardTitle}>خطوط التوقع</Text>
          <Text style={styles.cardSub}>
            حتى 5 مسارات مرتبة حسب أفضلية التصويب. الذهبي هو الأفضل.
          </Text>
          <View style={styles.shotGrid}>
            {SHOT_MODES.map(({mode, label, desc}) => (
              <TouchableOpacity key={mode}
                style={[styles.shotBtn,
                  selectedMode === mode && styles.shotBtnActive]}
                onPress={() => handleModeSelect(mode)}>
                <Text style={[styles.shotLabel,
                  selectedMode === mode && styles.shotLabelActive]}>{label}</Text>
                <Text style={styles.shotDesc}>{desc}</Text>
              </TouchableOpacity>
            ))}
          </View>

          <View style={styles.legend}>
            {LINE_LEGEND.map(item => (
              <LegendDot key={item.label} color={item.color} label={item.label} />
            ))}
            <LegendDot color="#FFFFFF" label="مسار قرص الضرب" />
            <LegendDot color="#D4AF37" label="ارتداد عن الحافة" />
            <LegendDot color="#D4AF37" label="القطعة ← الجيب" />
          </View>
        </View>

        {/* قوة الضربة */}
        <View style={styles.card}>
          <View style={styles.rowSpread}>
            <Text style={styles.cardTitle}>قوة الضربة</Text>
            <Text style={styles.valueLabel}>{sensitivity.toFixed(1)}x</Text>
          </View>
          <Slider style={styles.slider}
            minimumValue={0.3} maximumValue={3.0} step={0.1}
            value={sensitivity} onValueChange={handleSensitivityChange}
            minimumTrackTintColor="#FFD700" maximumTrackTintColor="#333"
            thumbTintColor="#FFD700" />
          <View style={styles.rowSpread}>
            <Text style={styles.sliderEndLabel}>خفيف</Text>
            <Text style={styles.sliderEndLabel}>قوي</Text>
          </View>
        </View>

        {/* دقة كشف القطع */}
        <View style={styles.card}>
          <View style={styles.rowSpread}>
            <Text style={styles.cardTitle}>دقة كشف القطع</Text>
            <Text style={[styles.valueLabel, {color: '#D4AF37'}]}>{detectThreshold}</Text>
          </View>
          <Text style={styles.cardSub}>
            Lower = detects more circles (more false positives).
            Raise to 35–45 to reduce ghost circles.
          </Text>
          <Slider style={styles.slider}
            minimumValue={12} maximumValue={50} step={1}
            value={detectThreshold} onValueChange={handleThresholdChange}
            minimumTrackTintColor="#D4AF37" maximumTrackTintColor="#333"
            thumbTintColor="#D4AF37" />
        </View>

        {/* How To Use */}
        <View style={styles.card}>
          <Text style={styles.cardTitle}>طريقة الاستخدام</Text>
          <Text style={styles.howToStep}>1. امنح إذن الظهور فوق التطبيقات</Text>
          <Text style={styles.howToStep}>2. Turn on the واجهة التصويب</Text>
          <Text style={styles.howToStep}>3. فعّل كشف القطع وامنح إذن تسجيل الشاشة</Text>
          <Text style={styles.howToStep}>4. افتح لعبة الكيرم وستظهر المسارات تلقائياً</Text>
          <Text style={styles.howToStep}>5. المسار الذهبي هو الأفضل، ثم بقية المسارات حسب الترتيب</Text>
          <Text style={styles.howToStep}>6. For التسديد التلقائي: enable "القيادة" in Android</Text>
          <Text style={styles.howToStep}>   Accessibility Settings, flip إطلاق تلقائي ON, then</Text>
          <Text style={styles.howToStep}>   لعبة الكيرم ليعمل التسديد عند استقرار اللوحة</Text>
          <Text style={styles.howToTip}>
            التسديد التلقائي waits for a stable board before firing — it will never
            activate while you are on this app. Use "نفّذ أفضل ضربة الآن"
            for a single manual trigger anytime.
          </Text>
        </View>

        <View style={styles.footer}>
          <Text style={styles.footerText}>
            القيادة v8.1 • Ghost-Ball AI • Stable التسديد التلقائي • Android 7+
          </Text>
        </View>
      </ScrollView>
    </View>
  );
}

function LegendDot({color, label}: {color: string; label: string}) {
  return (
    <View style={styles.legendItem}>
      <View style={[styles.legendSwatch, {backgroundColor: color}]} />
      <Text style={styles.legendLabel}>{label}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  root:          {flex: 1, backgroundColor: '#050505'},
  header:        {
    paddingTop: Platform.OS === 'android' ? StatusBar.currentHeight ?? 24 : 44,
    paddingBottom: 16, paddingHorizontal: 20,
    backgroundColor: '#101010', borderBottomWidth: 1, borderBottomColor: '#3A2D08',
  },
  logo:          {color: '#FFD700', fontSize: 26, fontWeight: '900', letterSpacing: 1},
  subtitle:      {color: '#B89B45', fontSize: 12, marginTop: 2},
  scroll:        {flex: 1},
  scrollContent: {padding: 16, paddingBottom: 40},
  permBanner:    {
    backgroundColor: '#2A1A00', borderWidth: 1, borderColor: '#FFD700',
    borderRadius: 10, padding: 14, marginBottom: 12,
  },
  permBannerText: {color: '#FFC', fontSize: 13},
  permBannerCta:  {color: '#FFD700', fontSize: 13, fontWeight: '700', marginTop: 4},
  card:           {
    backgroundColor: '#111111', borderRadius: 14, padding: 16,
    marginBottom: 14, borderWidth: 1, borderColor: '#3A2D08',
  },
  cardTitle:     {color: '#FFFFFF', fontSize: 16, fontWeight: '700', marginBottom: 4},
  cardSub:       {color: '#B89B45', fontSize: 12, marginBottom: 8},
  row:           {flexمباشرion: 'row', alignItems: 'center', justifyContent: 'space-between'},
  rowSpread:     {flexمباشرion: 'row', justifyContent: 'space-between', alignItems: 'center'},
  shotGrid:      {flexمباشرion: 'row', flexWrap: 'wrap', gap: 8, marginTop: 8},
  shotBtn:       {
    width: '47%', backgroundColor: '#1A1A1A', borderRadius: 10, padding: 12,
    borderWidth: 1.5, borderColor: '#5A4710', alignItems: 'flex-start',
  },
  shotBtnActive:  {borderColor: '#FFD700', backgroundColor: '#241B00'},
  shotLabel:      {color: '#AAA', fontSize: 14, fontWeight: '700'},
  shotLabelActive:{color: '#FFD700'},
  shotDesc:       {color: '#A58B42', fontSize: 10, marginTop: 3},
  legend:         {flexمباشرion: 'row', flexWrap: 'wrap', gap: 10, marginTop: 12},
  legendItem:     {flexمباشرion: 'row', alignItems: 'center'},
  legendSwatch:   {width: 12, height: 4, borderRadius: 2, marginRight: 6},
  legendLabel:    {color: '#AAA', fontSize: 11},
  slider:         {width: '100%', height: 36},
  sliderEndLabel: {color: '#A58B42', fontSize: 11},
  valueLabel:     {color: '#FFD700', fontSize: 16, fontWeight: '700'},
  shootNowBtn:    {
    marginTop: 12, paddingVertical: 12, borderRadius: 10,
    backgroundColor: '#0A2A10', alignItems: 'center',
    borderWidth: 1.5, borderColor: '#D4AF37',
  },
  shootNowText:   {color: '#D4AF37', fontSize: 15, fontWeight: '700'},
  btnDisabled:    {opacity: 0.35},
  howToStep:      {color: '#CCCCEE', fontSize: 13, marginBottom: 5, paddingLeft: 4},
  howToTip:       {
    color: '#FFD700', fontSize: 12, marginTop: 8,
    backgroundColor: '#22220A', padding: 10, borderRadius: 8,
  },
  footer:         {alignItems: 'center', marginTop: 10},
  footerText:     {color: '#444466', fontSize: 11},
});
